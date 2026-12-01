package com.smartmedication.assistant.data.remote

import com.smartmedication.assistant.config.ApiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

/**
 * 后端 HTTP 客户端。
 *
 * 失败判定的**顺序**是刻意的，不能改：
 *
 * 1. 先判 HTTP 状态码——FastAPI 的参数校验失败（422）与路径不存在（404）
 *    返回的是 `{"detail": ...}`，不是 `{success, message, data}`；先解信封会把
 *    422 误当成一个"success 字段缺失"的普通业务失败。
 * 2. 自己按 **UTF-8** 解字节，绕开响应头里声明的 charset。声明错了
 *    （`charset=iso-8859-1` 之类）会静默解出一串乱码而不报任何错，
 *    把垃圾中文直接端到老人眼前。
 * 3. 再解业务信封，`success != true` → 失败（后端 `message` 原样带出）。
 * 4. 最后解析 payload；字段缺失或类型漂移 → 收敛成"数据格式不正确"。
 *
 * 这套顺序逐条对应 Flutter 时代的客户端，那边的注释解释了每一步的坑；
 * Flutter 工程已随仓库整理移除，顺序本身照旧保留——**不能改**。
 */
class ApiClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = ApiConfig.BASE_URL,
) {

    private val json = Json {
        // 后端加字段不该让 App 崩（与 Dart 行为一致）；但必填字段缺失要报错，
        // 所以 DTO 里必填字段一律不给默认值。
        ignoreUnknownKeys = true
    }

    /**
     * 拍照核对专用的客户端。
     *
     * 从 [httpClient] 派生：**共享** dispatcher 与 connectionPool，
     * 所以不会多出一套连接池；也不要对它调 `close()`——那会关掉共享的 dispatcher。
     *
     * 为什么要单独的客户端：默认的 `callTimeout` 只有 15 秒，而模型识别要十几秒；
     * 更要命的是 OkHttp 的 `readTimeout` **默认只有 10 秒**，
     * 模型还没回完就被判超时，用户看到的是「网络连接失败」。
     */
    private val verifyClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(DEFAULT_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(VERIFY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(VERIFY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(VERIFY_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    // ---------- 读 ----------

    /**
     * `GET /plans/today`
     *
     * **契约完整性保留，生产不用**：本地优先之后首页读的是**本机库**
     * （「下一顿」由客户端自己算），这个端点只剩契约覆盖的意义——
     * 它是失败路径（charset 欺骗、超时、畸形 payload、业务失败没 message
     * 的兜底文案、body 是 JSON 但不是对象）唯一的覆盖点，删了就丢覆盖。
     */
    suspend fun fetchTodayPlan(): TodayPlanDto =
        envelopeData("GET", "/plans/today", FORMAT_ERROR_TODAY) { element ->
            json.decodeFromJsonElement<TodayPlanDto>(element)
        }

    /** `GET /records` */
    /**
     * `GET /records` —— 服药记录。
     *
     * @param sinceRecordId 只拉比它新的（增量）；null = 全量。
     * @param limit 本次最多拉多少条（**按 `record_id` 取**，不跳记录）。
     */
    suspend fun fetchRecords(
        sinceRecordId: Long? = null,
        limit: Int? = null,
    ): RecordsPage {
        val query = buildList {
            if (sinceRecordId != null) add("since_record_id=$sinceRecordId")
            if (limit != null) add("limit=$limit")
        }.joinToString("&")
        val path = if (query.isEmpty()) "/records" else "/records?$query"
        val groups = envelopeData("GET", path, FORMAT_ERROR_RECORDS) { element ->
            json.decodeFromJsonElement<List<RecordsGroupDto>>(element)
        }
        // ⚠️ **老后端没有 record_id** → 响应里一条都没有 →
        // `hasRecordId = false` → 客户端永久走全量（不能拿 0 当游标）。
        val ids = groups.flatMap { group -> group.records.mapNotNull { it.recordId } }
        return RecordsPage(
            groups = groups,
            hasRecordId = ids.isNotEmpty(),
            maxRecordId = ids.maxOrNull() ?: 0L,
        )
    }

    /** `GET /plans` */
    /**
     * `GET /plans` —— 计划列表。
     *
     * @param includeMedicines 带上 `?include=medicines`：让后端**顺带**把
     *   药物明细带回来，杀掉 N+1（以前是「列表 + 每条计划一次详情」，
     *   5 台设备 × 10 条计划 = 65 次请求/轮）。
     *   ⚠️ **老后端会忽略这个参数**：那时响应里没有 `medicines`，
     *   调用方要能降级回逐条拉详情（见 SyncEngine）。
     */
    suspend fun fetchPlans(includeMedicines: Boolean = false): List<PlanSummaryDto> =
        envelopeData(
            "GET",
            if (includeMedicines) "/plans?include=medicines" else "/plans",
            FORMAT_ERROR_PLANS,
        ) { element ->
            json.decodeFromJsonElement<List<PlanSummaryDto>>(element)
        }

    /** `GET /plans/{planId}` */
    suspend fun fetchPlan(planId: Int): PlanDetailDto =
        envelopeData("GET", "/plans/$planId", FORMAT_ERROR_PLANS) { element ->
            json.decodeFromJsonElement<PlanDetailDto>(element)
        }

    // ---------- 写 ----------

    /** `POST /plans` → 新建计划的 id */
    suspend fun createPlan(
        title: String,
        time: String,
        medicines: List<MedicineCreateDto>,
        repeat: RepeatRuleDto = RepeatRuleDto(),
    ): Int = envelopeData(
        "POST",
        "/plans",
        body = buildJsonObject {
            put("title", title)
            put("time", time)
            put("medicines", json.encodeToJsonElement(medicines))
            // 重复规则**必须一起发**：后端不带这个字段就是「每天都吃」。
            put("repeat", repeat.toJson())
        },
        formatErrorMessage = FORMAT_ERROR_SAVE,
    ) { element ->
        json.decodeFromJsonElement<PlanIdDto>(element).planId
    }

    /** `PUT /plans/{planId}` → 计划 id */
    /**
     * `PUT /plans/{planId}` → 改完之后的状态。
     *
     * @param baseVersion **客户端看到**的那个版本号（乐观并发护栏）。
     *   给了它而服务端已经不是那个版本 → 业务失败
     *   （`ApiException.errorCode == "version_conflict"`），**不覆盖**。
     *   ⚠️ **null = 不带这个字段** → 与老客户端完全一样（最后写入者赢）。
     *   ⚠️ Json **没开** `encodeDefaults`，所以 null 时这个键压根不出现。
     */
    suspend fun updatePlan(
        planId: Int,
        title: String,
        time: String,
        medicines: List<MedicineCreateDto>,
        repeat: RepeatRuleDto = RepeatRuleDto(),
        baseVersion: Int? = null,
    ): PlanUpdateResultDto = envelopeData(
        "PUT",
        "/plans/$planId",
        body = buildJsonObject {
            put("title", title)
            put("time", time)
            put("medicines", json.encodeToJsonElement(medicines))
            // PUT 是**全量覆盖**语义：重复规则也整个换掉。
            put("repeat", repeat.toJson())
            if (baseVersion != null) {
                put("base_version", baseVersion)
            }
        },
        formatErrorMessage = FORMAT_ERROR_SAVE,
    ) { element ->
        json.decodeFromJsonElement<PlanUpdateResultDto>(element)
    }

    /** `DELETE /plans/{planId}` */
    suspend fun deletePlan(planId: Int): Int = envelopeData(
        "DELETE",
        "/plans/$planId",
        formatErrorMessage = FORMAT_ERROR_SAVE,
    ) { element ->
        json.decodeFromJsonElement<PlanIdDto>(element).planId
    }

    /**
     * `POST /records/confirm`
     *
     * 重复确认时后端返回 `success: true` + 既有结果（`status` 可能是 `delayed`，
     * `confirm_time` 是**原来的**时间），不是错误。客户端要展示后端给的既有结果，
     * 不覆盖、不新增。
     */
    suspend fun confirm(planId: Int, verified: Boolean = false): ConfirmResultDto = envelopeData(
        "POST",
        "/records/confirm",
        // 用 DTO 构造请求体：ApiClient 的 Json **没开** `encodeDefaults`，
        // 所以 verified=false 时这个字段压根不进请求体——既有请求体逐字节不变
        // （`ApiClientWriteTest` 钉着）；verified=true 时才带上。
        body = json.encodeToJsonElement(
            ConfirmRecordDto(planId = planId, verified = verified)
        ),
        formatErrorMessage = FORMAT_ERROR_CONFIRM,
    ) { element ->
        json.decodeFromJsonElement<ConfirmResultDto>(element)
    }

    /**
     * `POST /records/snooze`
     *
     * 已确认过（`completed` / `delayed`）时后端返回业务失败
     * 「今天已经确认过服药，无需再次提醒」，由信封那一层带出来。
     */
    suspend fun snooze(planId: Int, delayMinutes: Int = 10): SnoozeResultDto = envelopeData(
        "POST",
        "/records/snooze",
        body = buildJsonObject {
            put("plan_id", planId)
            put("delay_minutes", delayMinutes)
        },
        formatErrorMessage = FORMAT_ERROR_SNOOZE,
    ) { element ->
        json.decodeFromJsonElement<SnoozeResultDto>(element)
    }

    /**
     * `POST /verify-image`：上传药片照片，和服药计划核对。
     *
     * 请求是 multipart/form-data：
     * - `image`：照片；
     * - `plan_json`：**本机**的计划快照（本地是权威，不依赖同步是否完成）；
     * - `plan_id`：远端 id，只是兜底；没有就不加这个 part。
     *
     * 业务失败（后端 `success:false`）由信封那一层带出来，消息是后端的原文。
     */
    suspend fun verifyImage(
        imageBytes: ByteArray,
        imageFileName: String = "medication.jpg",
        imageMediaType: String = "image/jpeg",
        planJson: String,
        planId: Int? = null,
        /**
         * 各味药的**参考照片**，下标与 `planJson` 里的 medicines 一一对应；
         * null = 那味药没有参考照片（**那个 part 就不发**）。
         *
         * ⚠️ **绝不能压缩掉空缺**：计划里第 0 味药没照片、第 1 味药有照片时，
         * 压成 `[bytes_of_medicine1]` 再发成 `reference_0`，后端就会拿**第 1 味药的
         * 参考图**去跟**第 0 味药**比——**比对错药**，而且是静默的，看不出来。
         * */
        references: List<ByteArray?> = emptyList(),
    ): VerifyImageResultDto {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "image",
                imageFileName,
                imageBytes.toRequestBody(imageMediaType.toMediaType()),
            )
            // 文本字段要**显式声明 charset**：裸的 addFormDataPart(name, value)
            // 不带 charset 声明，中文可能被按别的编码解释。
            .addFormDataPart(
                "plan_json",
                null,
                planJson.toRequestBody(TEXT_MEDIA_TYPE),
            )
            .apply {
                // 没有远端 id 就不加这个 part——不要发一个空字段过去。
                if (planId != null) {
                    addFormDataPart(
                        "plan_id",
                        null,
                        planId.toString().toRequestBody(TEXT_MEDIA_TYPE),
                    )
                }
                // 参考照片：**part 名带下标**，与 plan_json.medicines[i] 一一对应。
                // 靠 multipart 的先后顺序对应是错的——顺序一旦错位就比对错药。
                references.forEachIndexed { index, bytes ->
                    if (bytes != null) {
                        addFormDataPart(
                            "reference_$index",
                            "reference_$index.jpg",
                            bytes.toRequestBody(imageMediaType.toMediaType()),
                        )
                    }
                }
            }
            .build()

        return envelopeData(
            method = "POST",
            path = "/verify-image",
            formatErrorMessage = FORMAT_ERROR_VERIFY,
            requestBody = multipart,
            client = verifyClient,
        ) { element ->
            json.decodeFromJsonElement<VerifyImageResultDto>(element)
        }
    }

    /**
     * `POST /ai/identify`：上传一张照片，识别出药名与外观（**建计划时用**）。
     *
     * 单图 multipart，part 名就是 `image`。
     * 走**同一个** [verifyClient]：模型要十几秒，默认的 readTimeout 只有 10 秒，
     * 会误报成「网络连接失败」。
     *
     * 识别只是**替用户省打字**：认出来的药名可能错，客户端必须允许用户改。
     */
    suspend fun identifyMedicine(
        imageBytes: ByteArray,
        imageFileName: String = "medication.jpg",
        imageMediaType: String = "image/jpeg",
    ): IdentifyResultDto {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "image",
                imageFileName,
                imageBytes.toRequestBody(imageMediaType.toMediaType()),
            )
            .build()

        return envelopeData(
            method = "POST",
            path = "/ai/identify",
            formatErrorMessage = FORMAT_ERROR_IDENTIFY,
            requestBody = multipart,
            client = verifyClient,
        ) { element ->
            json.decodeFromJsonElement<IdentifyResultDto>(element)
        }
    }

    // ---------- 内部 ----------

    private suspend fun <T> envelopeData(
        method: String,
        path: String,
        formatErrorMessage: String,
        body: JsonElement? = null,
        /** multipart 走这条：请求体自己构造好传进来。 */
        requestBody: RequestBody? = null,
        /** 上传等慢请求用带长超时的客户端；默认用本客户端的。 */
        client: OkHttpClient = httpClient,
        parse: (JsonElement) -> T,
    ): T = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder().url(baseUrl + path)
        when (method) {
            "GET" -> requestBuilder.get()
            "DELETE" -> requestBuilder.delete()
            else -> requestBuilder.method(
                method,
                requestBody ?: (body ?: JsonNull).toString().toRequestBody(JSON_MEDIA_TYPE),
            )
        }
        val request = requestBuilder.build()

        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            // 连接失败 / 超时一律收敛成同一种中文提示，
            // 页面不需要认识 IOException 的脸。
            // 但失败原因要留痕：连不上、被明文策略拦掉、超时……长得都像，
            // 没有日志根本查不动。
            LOGGER.log(Level.WARNING, "请求失败：$method $path", e)
            throw ApiException(MESSAGE_NETWORK_ERROR)
        }

        response.use {
            val code = it.code
            if (code !in 200..299) {
                throw ApiException(httpErrorMessage(code), code)
            }

            val text = try {
                decodeUtf8Strict(it.body.bytes())
            } catch (e: CharacterCodingException) {
                throw ApiException("服务器返回的内容无法解析（$code）", code)
            }

            val bodyElement = try {
                json.parseToJsonElement(text)
            } catch (e: SerializationException) {
                throw ApiException("服务器返回的内容无法解析（$code）", code)
            }

            val envelope = bodyElement as? JsonObject
            if (envelope == null || envelope.boolField("success") != true) {
                val message = envelope?.stringField("message")
                throw ApiException(
                    if (!message.isNullOrEmpty()) message else MESSAGE_REQUEST_FAILED,
                    code,
                    // 机器可读的失败类别（如「药名对不上」）。
                    // 页面要按失败原因给不同的出路时靠它 ——
                    // 「重新拍照」与「同图重试」不能混。
                    errorCode = envelope?.stringField("error_code"),
                )
            }

            try {
                parse(envelope["data"] ?: JsonNull)
            } catch (e: SerializationException) {
                // DTO 里的必填字段缺失、类型漂移、data 为 null……
                // 一律变成同一条"数据格式不正确"，不让脏数据进 UI。
                throw ApiException(formatErrorMessage, 200)
            } catch (e: IllegalArgumentException) {
                throw ApiException(formatErrorMessage, 200)
            }
        }
    }

    private fun httpErrorMessage(statusCode: Int): String = when (statusCode) {
        404 -> "找不到该服务地址，请检查服务是否已启动（$statusCode）"
        422 -> "请求参数不正确（$statusCode）"
        else -> "服务器暂时不可用，请稍后重试（$statusCode）"
    }

    /**
     * 释放底层连接。
     *
     * 只由**持有**本客户端的一方在生命周期末尾调用（把 client 借出去的调用方不该关它）。
     *
     * **生产用不到**（进程结束自然回收），**测试要靠它**：
     * 单测里要释放 dispatcher 与连接池，否则线程池挂着不退。
     */
    fun close() {
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    companion object {
        private val LOGGER: Logger = Logger.getLogger("SmaApi")

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** multipart 里的文本字段：必须显式声明 charset，中文才不会乱码。 */
        private val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()

        /**
         * **连接**超时：TCP 握手慢是弱网下的常态（老人常用场景）。
         *
         * ⚠️ OkHttp 的默认值里，`connectTimeout` 是 10 秒、`readTimeout` 也是 10 秒，
         * 而 `callTimeout` 只是总闸——只设总闸的话，「连接成功但迟迟读不到响应」
         * 会在 10 秒的 readTimeout 上被判成「网络连接失败」，
         * 可服务器那边其实还在算（拍照核对要十几秒）。
         *
         * 所以 connect / read / write 三档都要**显式**给足，
         * 不能靠 OkHttp 的默认值。
         */
        val DEFAULT_CONNECT_TIMEOUT_SECONDS: Long = 15

        /** **读**超时：等服务器响应。 */
        val DEFAULT_READ_TIMEOUT_SECONDS: Long = 20

        /** **写**超时：发请求体（上传照片）。 */
        val DEFAULT_WRITE_TIMEOUT_SECONDS: Long = 30

        /** **总**超时：覆盖整个调用（含读响应体）。必须 >= 读超时。 */
        val DEFAULT_CALL_TIMEOUT_SECONDS: Long = 30

        /**
         * 拍照核对的等待上限。
         *
         * 模型识别要十几秒，默认的 15 秒（以及 OkHttp 默认的 10 秒 readTimeout）
         * 都不够——超时会被用户看成「网络连接失败」。
         */
        private const val VERIFY_TIMEOUT_SECONDS = 60L

        /** 上传照片的写超时：照片小，但慢网下也要给够。 */
        private const val VERIFY_WRITE_TIMEOUT_SECONDS = 30L

        private const val MESSAGE_NETWORK_ERROR = "网络连接失败，请检查网络后重试"
        private const val MESSAGE_REQUEST_FAILED = "请求失败，请稍后重试"
        private const val FORMAT_ERROR_TODAY = "今日计划数据格式不正确，请稍后重试"
        private const val FORMAT_ERROR_RECORDS = "服药记录数据格式不正确，请稍后重试"
        private const val FORMAT_ERROR_PLANS = "服药计划数据格式不正确，请稍后重试"
        private const val FORMAT_ERROR_SAVE = "服药计划保存失败，请稍后重试"
        private const val FORMAT_ERROR_CONFIRM = "服药记录保存失败，请稍后重试"
        private const val FORMAT_ERROR_SNOOZE = "提醒设置失败，请稍后重试"
        private const val FORMAT_ERROR_VERIFY = "识别结果数据格式不正确，请稍后重试"
        private const val FORMAT_ERROR_IDENTIFY = "药物识别结果数据格式不正确，请稍后重试"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            // ⚠️ **四档都要显式设**：只设 callTimeout 的话，readTimeout 仍是
            // OkHttp 的默认 10 秒——「连上了但迟迟读不到响应」会在 10 秒上
            // 被判成「网络连接失败」，可服务器那边还在算。
            .connectTimeout(DEFAULT_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(DEFAULT_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(DEFAULT_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            // 总闸：覆盖整个调用（含读响应体），必须 >= 读超时。
            .callTimeout(DEFAULT_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        /**
         * 严格按 UTF-8 解码。非法字节序列**报错**而不是替换成 U+FFFD——
         * 静默替换出来的乱码会被当成正常中文展示出去。
         */
        internal fun decodeUtf8Strict(bytes: ByteArray): String {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }
    }
}

/** 字段可能是对象/数组时不能直接 `jsonPrimitive`（会抛异常），先做一次安全取值。 */
private fun JsonObject.boolField(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.stringField(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull

/**
 * 重复规则 → 请求体里的 `repeat` 对象。
 *
 * **手写，不走 `encodeToJsonElement`**：ApiClient 的 Json **没开** `encodeDefaults`，
 * 序列化会把默认值（`days_of_week = []`、`interval_days = 1`、
 * `start_date = null`）全省掉——请求体的形状就不确定了。
 * 这里显式写全五个字段，与后端 `repeat_payload` 的形状**一模一样**。
 */
private fun RepeatRuleDto.toJson(): JsonObject = buildJsonObject {
    put("type", type)
    put("days_of_week", JsonArray(daysOfWeek.map { JsonPrimitive(it) }))
    put("interval_days", intervalDays)
    put("start_date", startDate?.let { JsonPrimitive(it) } ?: JsonNull)
    put("end_date", endDate?.let { JsonPrimitive(it) } ?: JsonNull)
}
