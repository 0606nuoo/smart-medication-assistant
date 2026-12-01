package com.smartmedication.assistant.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 后端契约的数据传输对象。
 *
 * 字段与 `docs/api_design.md` / `backend/main.py` 一一对应，但**以实现为准**——
 * 文档与实现在两处不一致，这里按实现建模（并在 KDoc 里标出）：
 *
 * - `/plans/today` 的 `next_plan.medicines` **不带 `note`**（只有 `GET /plans/{id}` 带）；
 * - `/plans/today` 的 `plans[]` 条目**不带 `title`**；
 * - `/records` 的 `time` 是 `HH:mm`，不是文档里写的完整时间戳；
 * - `/records` 的 `title` **可为 null**（计划已删、名称快照取不回来）。
 *
 * 必填字段不给默认值：字段缺失必须报错（收敛成"数据格式不正确"），
 * 不能悄悄变成空值——那等于替老人编造数据。
 */

@Serializable
data class MedicineDto(
    @SerialName("medicine_id") val medicineId: Int,
    val name: String,
    val count: Int,
    val note: String? = null,
    /**
     * 外观描述（可选）。
     *
     * `/plans/today` 的 `next_plan.medicines` **不带**这个字段，
     * 只有 `GET /plans/{id}` 带 → 可空、带默认值。
     */
    val appearance: String? = null,
)

@Serializable
data class PlanDto(
    @SerialName("plan_id") val planId: Int,
    val title: String,
    /** 计划时间，`HH:mm`。后端按**字符串比较**挑下一顿，所以必须补零。 */
    val time: String,
    val medicines: List<MedicineDto>? = null,
    val status: String? = null,
    /** 重复规则；`/plans/today` 的 `next_plan` 带它。老后端不带 → null（未知）。 */
    val repeat: RepeatRuleDto? = null,
)

/**
 * 重复规则（后端 `backend/main.py::RepeatIn`）。
 *
 * ⚠️ **外层的那个 `repeat` 字段要可空**：null = 后端压根没这个字段
 * （用户升级了 App、后端还是旧版）= **未知**，不是「每天」。
 * 把 null 当成「每天」去比 → 恒判漂移 → 每 60 秒推一次 PUT，
 * 「待同步」计数永远不降（`appearance` 那个坑的同款）。
 */
@Serializable
data class RepeatRuleDto(
    /** `daily` / `weekly` / `interval`。 */
    val type: String = "daily",
    /** ISO 星期编号：1 = 周一 … 7 = 周日。**顺序无关**——后端去重并升序返回。 */
    @SerialName("days_of_week") val daysOfWeek: List<Int> = emptyList(),
    /** 每 N 天一次（`interval` 用，>= 2）。 */
    @SerialName("interval_days") val intervalDays: Int = 1,
    /** `yyyy-MM-dd`；null = 没有下限。 */
    @SerialName("start_date") val startDate: String? = null,
    /** `yyyy-MM-dd`；null = 没有上限。 */
    @SerialName("end_date") val endDate: String? = null,
)

@Serializable
data class TodayStatusEntryDto(
    @SerialName("plan_id") val planId: Int,
    val time: String,
    val status: String,
)

@Serializable
data class TodayPlanDto(
    /** `yyyy-MM-dd` */
    val date: String,
    @SerialName("next_plan") val nextPlan: PlanDto? = null,
    val plans: List<TodayStatusEntryDto>,
)

@Serializable
data class MedicationRecordDto(
    /**
     * 服务端的记录编号（**增量拉取的游标**）。
     *
     * ⚠️ **null = 老后端没有这个字段** = 不知道 → 客户端永久走全量拉取。
     * 塌成 0 的话会以为"从 0 开始"→ 反而变成从头拉（其实无害），
     * 但语义上 0 与 null 要分清：null = 不知道，0 = 真的从 0 开始。
     */
    @SerialName("record_id") val recordId: Long? = null,
    /** `HH:mm` */
    val time: String,
    /** 计划名称快照，可能为 null（计划已删）。 */
    val title: String? = null,
    val status: String,
    /**
     * 本次服药是否经过拍照核对。
     *
     * 老后端不带这个字段 → 解码成 false（**诚实的默认**：没核对过就是没核对过）。
     */
    val verified: Boolean = false,
)

@Serializable
data class RecordsGroupDto(
    /** `yyyy-MM-dd` */
    val date: String,
    val records: List<MedicationRecordDto>,
)

// ---------- 写路径的请求体 ----------

@Serializable
data class MedicineCreateDto(
    val name: String,
    val count: Int,
    val note: String = "",
    /**
     * 外观描述；没填就发空串（后端存成空字符串）。
     *
     * ApiClient 的 Json **没开** `encodeDefaults`，所以没填时这个字段
     * 压根不会出现在请求体里——既有请求体逐字节不变。
     */
    val appearance: String = "",
)

@Serializable
data class ConfirmRecordDto(
    @SerialName("plan_id") val planId: Int,
    /**
     * 本次服药是否经过拍照核对。
     *
     * 默认 false——**没核对过就是没核对过**，不猜。
     *
     * ApiClient 的 Json **没开** `encodeDefaults`，所以默认时这个字段
     * 压根不进请求体——既有请求体逐字节不变（`ApiClientWriteTest` 钉着）。
     */
    val verified: Boolean = false,
)

// ---------- 写路径的响应体 ----------

@Serializable
data class PlanSummaryDto(
    @SerialName("plan_id") val planId: Int,
    val title: String,
    val time: String,
    /**
     * 重复规则。
     *
     * **远端快照以这里为准**：快照是「列表 + 详情」合并出来的，详情可能取不到
     * （404 或网络抖动）——重复规则只挂在详情上 → 快照里没有 → 每轮同步
     * 都判成漂移。
     *
     * 可空是为了区分「后端没有这个字段」（老后端 = 未知）与「后端说是每天」。
     */
    val repeat: RepeatRuleDto? = null,
    /**
     * 药物明细（`GET /plans?include=medicines` 时才有）。
     *
     * ⚠️ **null 与空数组是两件事**：
     * - `null` = 老后端压根没这个字段 → 客户端要**降级**去逐条拉详情；
     * - 空数组 = 后端说"这条计划没有药物"。
     *
     * 塌成空数组的话，老后端会被误判成"没有药物" → 药物全丢。
     */
    val medicines: List<MedicineDto>? = null,
    /**
     * 远端这条计划的版本号（**乐观并发护栏**）。
     *
     * ⚠️ **null = 老后端没有这个字段** = 不知道 → 不做版本判断，
     * 行为与今天完全一样。
     */
    val version: Int? = null,
    /** 最后修改时刻（UTC ISO-8601）。给人看的，客户端不用它做判断。 */
    val updatedAt: String? = null,
)

@Serializable
data class PlanDetailDto(
    @SerialName("plan_id") val planId: Int,
    val title: String,
    val time: String,
    val medicines: List<MedicineDto>,
    val repeat: RepeatRuleDto? = null,
    /** 版本号（乐观并发护栏）；null = 老后端没有这个字段。 */
    val version: Int? = null,
    /** 最后修改时刻（UTC ISO-8601）。 */
    val updatedAt: String? = null,
)

/**
 * 一页服药记录。
 *
 * @param hasRecordId 响应里有没有 `record_id`（老后端没有 → 永久走全量）。
 * @param maxRecordId 本页最大的 `record_id`（下一轮的增量游标）。
 */
data class RecordsPage(
    val groups: List<RecordsGroupDto>,
    val hasRecordId: Boolean,
    val maxRecordId: Long,
)

@Serializable
data class PlanIdDto(
    @SerialName("plan_id") val planId: Int,
)

/**
 * `PUT /plans/{id}` 的返回。
 *
 * ⚠️ **带版本号**：客户端要靠它更新本地记的「远端版本」，
 * 下一轮才知道远端有没有比自己新。
 */
@Serializable
data class PlanUpdateResultDto(
    @SerialName("plan_id") val planId: Int,
    /** 改完之后的版本号；null = 老后端没有这个字段。 */
    val version: Int? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class ConfirmResultDto(
    @SerialName("plan_id") val planId: Int,
    /** 重复确认时可能是 `delayed`（已存的状态），客户端不得覆盖 UI。 */
    val status: String,
    @SerialName("confirm_time") val confirmTime: String? = null,
)

@Serializable
data class SnoozeResultDto(
    @SerialName("plan_id") val planId: Int,
    @SerialName("next_reminder_time") val nextReminderTime: String,
)

// ---------- 拍照核对 ----------

/**
 * 拍照核对的响应。
 *
 * 字段与 `docs/api_design.md` 第 9 章一一对应。
 * `matched` / `result_message` 必填——它们是这一轮核对的结论；
 * `detected` / `differences` 给空列表兜底，后端偶尔不带这两项也不该崩。
 */
@Serializable
data class VerifyImageResultDto(
    val matched: Boolean,
    val detected: List<VerifyDetectedDto> = emptyList(),
    val differences: List<VerifyDifferenceDto> = emptyList(),
    @SerialName("result_message") val resultMessage: String,
    @SerialName("needs_manual_confirmation") val needsManualConfirmation: Boolean = false,
    @SerialName("plan_source") val planSource: String? = null,
)

/** 识别到的一类药片。 */
@Serializable
data class VerifyDetectedDto(
    val name: String,
    val count: Int,
    val confidence: Double,
    /** "package"（药盒/药板上读到了中文药名）/ "appearance"（散装药片，只读出外观）/ null。 */
    val source: String? = null,
    val appearance: String? = null,
    /** 匹配上了计划里的哪味药（填计划里的药名）；没匹配上为 null。 */
    @SerialName("matched_name") val matchedName: String? = null,
)

/** 与服药计划的差异。 */
@Serializable
data class VerifyDifferenceDto(
    val name: String,
    val expected: Int,
    val detected: Int,
    /** "missing"（计划里有没拍到）/ "extra"（拍到了计划里没有）/ "count_mismatch"（数量对不上）。 */
    val reason: String? = null,
)

// ---------- 拍照核对：请求体 ----------

/**
 * multipart 里 `plan_json` 字段的内容：**本机**的服药计划快照。
 *
 * 客户端是本地优先架构，服药计划以本机为准——把快照随照片一起发，
 * 核对就**不依赖同步是否完成**，也不受后端数据滞后影响。
 */
@Serializable
data class PlanSnapshotPayload(
    val title: String,
    /** `HH:mm`，必须补零。 */
    val time: String,
    val medicines: List<PlanMedicinePayload>,
)

/** 计划快照里的一味药。 */
@Serializable
data class PlanMedicinePayload(
    val name: String,
    val count: Int,
    /**
     * 外观描述；没填就发空字符串。
     *
     * **绝不能传 null**：后端把这个字段声明成 `str`，传 null 会让参数校验失败，
     * 整个请求被回成「计划信息格式不正确」，老人根本看不出哪里错了。
     */
    val appearance: String = "",
)

// ---------- AI 识别药物（建计划时） ----------

/**
 * `POST /ai/identify` 的结果：一张照片识别出的药物。
 *
 * **识别只是替用户省打字**：name 可能认错，客户端必须允许用户改。
 * 真正作为核对基准的是**照片**，不是这段文字。
 */
@Serializable
data class IdentifyResultDto(
    /** 识别出的药物名称。可能认错，允许用户改。 */
    val name: String = "",
    /** 外观描述（颜色、形状、刻字），回填到计划的 `appearance` 字段。 */
    val appearance: String = "",
    /** 一句话的整体描述（包装形态等），仅供显示。 */
    val description: String = "",
    /** 照片里数出的片数。 */
    val count: Int = 0,
    /** 识别置信度，0–1。 */
    val confidence: Double = 0.0,
)
