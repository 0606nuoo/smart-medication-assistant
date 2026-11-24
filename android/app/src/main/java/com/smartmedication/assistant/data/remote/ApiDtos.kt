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
    /** `HH:mm` */
    val time: String,
    /** 计划名称快照，可能为 null（计划已删）。 */
    val title: String? = null,
    val status: String,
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
data class PlanCreateDto(
    val title: String,
    /** `HH:mm`，必须补零 */
    val time: String,
    val medicines: List<MedicineCreateDto>,
)

@Serializable
data class ConfirmRecordDto(
    @SerialName("plan_id") val planId: Int,
)

@Serializable
data class SnoozeRecordDto(
    @SerialName("plan_id") val planId: Int,
    /** 必须 > 0；不传时后端默认 10 分钟。 */
    @SerialName("delay_minutes") val delayMinutes: Int = 10,
)

// ---------- 写路径的响应体 ----------

@Serializable
data class PlanSummaryDto(
    @SerialName("plan_id") val planId: Int,
    val title: String,
    val time: String,
)

@Serializable
data class PlanDetailDto(
    @SerialName("plan_id") val planId: Int,
    val title: String,
    val time: String,
    val medicines: List<MedicineDto>,
)

@Serializable
data class PlanIdDto(
    @SerialName("plan_id") val planId: Int,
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
