package com.smartmedication.assistant.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 服药记录 / 服药计划的状态。
 *
 * 四个取值与状态契约一致（`pending` / `completed` / `delayed` / `unconfirmed`）。
 *
 * - [PENDING] 与 [UNCONFIRMED] **都未完成**。
 *   [PENDING] 是「待完成」，[UNCONFIRMED] 是「待确认」——
 *   后者是**客户端本地派生的显示态**：过了计划时刻 + 宽限期还没确认
 *   （漏服），见 `TodayPlanner.statusOf`。
 *   **不落库、不上传**：`unconfirmed` 在后端仍然没有产生路径，
 *   线上字符串只是契约里的一个取值（不许改）。
 * - [DELAYED] 表示"延迟完成"，**不是** snooze（snooze 保持 pending）。
 * - 数据库没有 CHECK 约束，遇到未知字符串兜底为 [PENDING] 而不是崩掉。
 *
 * 本地优先之后这个枚举**要能落盘**（本地库里的记录带着状态），所以加了
 * `@Serializable` + `@SerialName`：**线上字符串仍然是唯一事实来源**，
 * `@SerialName` 就是把 [wire] 固定下来，序列化出来的值与后端一模一样。
 * 反方向由 [fromWire] 负责（未知值兜底 [PENDING]）。
 */
@Serializable
enum class DoseStatus(val wire: String, val label: String) {
    @SerialName("pending")
    PENDING("pending", "待完成"),

    @SerialName("completed")
    COMPLETED("completed", "已完成"),

    @SerialName("delayed")
    DELAYED("delayed", "延迟完成"),

    @SerialName("unconfirmed")
    UNCONFIRMED("unconfirmed", "待确认");

    /** 已完成（含延迟完成）。`pending` / `unconfirmed` 都算未完成。 */
    val isCompleted: Boolean
        get() = this == COMPLETED || this == DELAYED

    companion object {
        fun fromWire(value: String): DoseStatus =
            entries.firstOrNull { it.wire == value } ?: PENDING
    }
}
