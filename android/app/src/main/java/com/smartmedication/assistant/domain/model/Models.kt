package com.smartmedication.assistant.domain.model

import com.smartmedication.assistant.domain.DoseStatus

/**
 * 领域模型：界面真正使用的那一套类型。
 *
 * 与 `data/remote` 里的 DTO 分开，是为了让**契约的坑**只在一个地方被消化：
 * 状态字符串在映射层就变成 [DoseStatus]，界面再也拿不到裸字符串。
 */
data class Medicine(
    val id: Int,
    val name: String,
    val count: Int,
    val note: String?,
)

data class Plan(
    val id: Int,
    val title: String,
    /** `HH:mm` */
    val time: String,
    val medicines: List<Medicine>,
    val status: DoseStatus?,
)

data class TodayEntry(
    val planId: Int,
    /** `HH:mm` */
    val time: String,
    val status: DoseStatus,
)

data class TodayPlan(
    /** `yyyy-MM-dd` */
    val date: String,
    /** null = 后端说今天确实没有下一次服药 */
    val nextPlan: Plan?,
    val entries: List<TodayEntry>,
)

data class DoseRecord(
    /** `HH:mm` */
    val time: String,
    /** 计划名称快照；null = 计划已删且快照取不回来 */
    val title: String?,
    val status: DoseStatus,
)

data class RecordsGroup(
    /** `yyyy-MM-dd` */
    val date: String,
    val records: List<DoseRecord>,
)

/** `GET /plans` 的条目：只有 id、名称、时间。 */
data class PlanSummary(
    val id: Int,
    val title: String,
    val time: String,
)

/** `GET /plans/{id}` 的完整信息，含药物明细（这里**有** note）。 */
data class PlanDetail(
    val id: Int,
    val title: String,
    val time: String,
    val medicines: List<Medicine>,
)

/** `POST /records/confirm` 的结果。 */
data class ConfirmResult(
    val planId: Int,
    val status: DoseStatus,
    /** 重复确认时是**原来的**确认时间，客户端不得覆盖。 */
    val confirmTime: String?,
)

/** `POST /records/snooze` 的结果。 */
data class SnoozeResult(
    val planId: Int,
    /** 下次提醒时刻，`yyyy-MM-dd HH:mm:ss`。 */
    val nextReminderTime: String,
)
