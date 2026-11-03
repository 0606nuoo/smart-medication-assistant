package com.smartmedication.assistant.data.remote

import com.smartmedication.assistant.config.ApiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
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
 * 这套顺序与 Flutter 版（`legacy/flutter-app/lib/data/api_client.dart`）逐条对应，
 * 那边的注释解释了每一步的坑。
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

    /** `GET /plans/today` */
    suspend fun fetchTodayPlan(): TodayPlanDto =
        getEnvelopeData("/plans/today", FORMAT_ERROR_TODAY) { element ->
            json.decodeFromJsonElement<TodayPlanDto>(element)
        }

    /** `GET /records` */
    suspend fun fetchRecords(): List<RecordsGroupDto> =
        getEnvelopeData("/records", FORMAT_ERROR_RECORDS) { element ->
            json.decodeFromJsonElement<List<RecordsGroupDto>>(element)
        }

    private suspend fun <T> getEnvelopeData(
        path: String,
        formatErrorMessage: String,
        parse: (JsonElement) -> T,
    ): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl + path).get().build()

        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            // 连接失败 / 超时一律收敛成同一种中文提示，
            // 页面不需要认识 IOException 的脸。
            // 但失败原因要留痕：连不上、被明文策略拦掉、超时……长得都像，
            // 没有日志根本查不动。
            LOGGER.log(Level.WARNING, "请求失败：$path", e)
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

            val body = try {
                json.parseToJsonElement(text)
            } catch (e: SerializationException) {
                throw ApiException("服务器返回的内容无法解析（$code）", code)
            }

            val envelope = body as? JsonObject
            if (envelope == null || envelope.boolField("success") != true) {
                val message = envelope?.stringField("message")
                throw ApiException(
                    if (!message.isNullOrEmpty()) message else MESSAGE_REQUEST_FAILED,
                    code,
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
     */
    fun close() {
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    companion object {
        private val LOGGER: Logger = Logger.getLogger("SmaApi")

        /** 单次请求的默认等待上限。弱信号下连接可能既不报错也不返回，页面会一直转圈。 */
        val DEFAULT_TIMEOUT_SECONDS: Long = 15

        private const val MESSAGE_NETWORK_ERROR = "网络连接失败，请检查网络后重试"
        private const val MESSAGE_REQUEST_FAILED = "请求失败，请稍后重试"
        private const val FORMAT_ERROR_TODAY = "今日计划数据格式不正确，请稍后重试"
        private const val FORMAT_ERROR_RECORDS = "服药记录数据格式不正确，请稍后重试"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            // 覆盖整个调用（含读响应体），与 Dart 侧 `.timeout(15s)` 的语义一致。
            .callTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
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
