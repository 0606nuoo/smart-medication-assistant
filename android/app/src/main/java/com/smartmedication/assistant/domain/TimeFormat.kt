package com.smartmedication.assistant.domain

/**
 * 计划时间的格式处理。
 *
 * **为什么必须补零**：后端挑"下一顿"用的是**字符串比较**
 * （`row["time"] >= current_time`，见 `backend/main.py`），不是时间比较。
 * 所以 `"9:00"` 会被排到 `"10:00"` 后面，挑出错的下一顿。
 * 客户端提交前一律规范成 `HH:mm`。
 */
object TimeFormat {

    private val PATTERN = Regex("^([01]?\\d|2[0-3]):([0-5]?\\d)$")

    /** 把 `"9:00"` 规范成 `"09:00"`；不合法时返回 null。 */
    fun normalize(value: String): String? {
        val match = PATTERN.matchEntire(value.trim()) ?: return null
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toInt()
        return "%02d:%02d".format(hour, minute)
    }

    fun isValid(value: String): Boolean = normalize(value) != null

    /** 当前时刻的 `HH:mm`（本地时区）。 */
    fun nowTime(): String {
        val now = java.time.LocalTime.now()
        return "%02d:%02d".format(now.hour, now.minute)
    }
}
