package com.smartmedication.assistant.domain

/**
 * 服药记录 / 服药计划的状态。
 *
 * 四个取值与状态契约一致（`pending` / `completed` / `delayed` / `unconfirmed`）。
 *
 * - [PENDING] 与 [UNCONFIRMED] **都未完成**，界面上都显示「待完成」——
 *   枚举要如实反映契约，界面要不要区分是另一回事。
 * - [DELAYED] 表示"延迟完成"，**不是** snooze（snooze 保持 pending）。
 * - 数据库没有 CHECK 约束，遇到未知字符串兜底为 [PENDING] 而不是崩掉。
 */
enum class DoseStatus(val wire: String, val label: String) {
    PENDING("pending", "待完成"),
    COMPLETED("completed", "已完成"),
    DELAYED("delayed", "延迟完成"),
    UNCONFIRMED("unconfirmed", "待完成");

    /** 已完成（含延迟完成）。`pending` / `unconfirmed` 都算未完成。 */
    val isCompleted: Boolean
        get() = this == COMPLETED || this == DELAYED

    companion object {
        fun fromWire(value: String): DoseStatus =
            entries.firstOrNull { it.wire == value } ?: PENDING
    }
}
