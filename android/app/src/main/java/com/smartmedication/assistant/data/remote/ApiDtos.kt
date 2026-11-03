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
