package com.smartmedication.assistant.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 重复规则的类型。
 *
 * 与后端 `backend/main.py::RepeatIn.type` 一一对应：
 * `daily`（每天）/ `weekly`（每周指定的那几天）/ `interval`（每 N 天）。
 */
@Serializable
enum class RepeatType {
    @SerialName("daily") DAILY,
    @SerialName("weekly") WEEKLY,
    @SerialName("interval") INTERVAL,
    ;

    /** 线上的取值（后端 `RepeatIn.type` 的字面量）。 */
    val wire: String
        get() = when (this) {
            DAILY -> "daily"
            WEEKLY -> "weekly"
            INTERVAL -> "interval"
        }

    /** 紧凑编码用的一个字母（见 [RepeatRule.key]）。 */
    val code: String
        get() = when (this) {
            DAILY -> "d"
            WEEKLY -> "w"
            INTERVAL -> "i"
        }

    companion object {
        /**
         * 线上的取值 → 类型。
         *
         * 不认识的值兜底为 [DAILY]：后端只接受三种取值，能跑到这里的未知值
         * 只可能是外部改库。**宁可多提醒也不要漏**——兜底成每天比兜底成
         * 「永远不响」安全。
         */
        fun fromWire(value: String): RepeatType =
            entries.firstOrNull { it.wire == value } ?: DAILY
    }
}

/**
 * 一条服药计划的**重复规则**。
 *
 * ## 判定语义必须与后端逐条一致
 *
 * 后端 `backend/main.py::doses_on` 是唯一的判定入口，客户端照同一套语义实现：
 *
 * ```
 * if start_date and day < start_date:  return False
 * if end_date   and day > end_date:    return False
 * daily     -> True
 * weekly    -> day.isoweekday() in days_of_week
 * interval  -> start_date 为 None 时 True（兜底）
 *             否则 (day - start_date).days % interval_days == 0
 * ```
 *
 * 两边算得不一样，老人看到的界面就会和通知对不上——
 * 所以 `RepeatRuleTest` 里的那张表与后端 `backend/tests/test_api.py` 的
 * 重复规则用例**是同一张表**。
 *
 * ## 为什么 `daysOfWeek` 是集合
 *
 * 后端把星期**去重并按升序**返回（`RepeatIn._check_repeat`）。
 * 「周一三五」和「三五周一」是同一条规则——按顺序比会判成「远端漂移」，
 * 然后每 60 秒推一次 PUT，永远推不完（`appearance` 那个坑的同款）。
 * 用 `Set` 天然与顺序无关。
 *
 * ## 归一化
 *
 * [normalized] 把规则压成**唯一形态**（DAILY/WEEKLY 的 `intervalDays` 恒 1、
 * INTERVAL 的 `daysOfWeek` 恒空、星期排序）。比对本地与远端时**必须**先归一化。
 */
@Serializable
data class RepeatRule(
    val type: RepeatType = RepeatType.DAILY,
    /** ISO 星期编号：1 = 周一 … 7 = 周日。 */
    val daysOfWeek: Set<Int> = emptySet(),
    /** 每 N 天一次（INTERVAL 用）。后端要求 >= 2。 */
    val intervalDays: Int = 1,
    /** `yyyy-MM-dd`；null = 没有下限。 */
    val startDate: String? = null,
    /** `yyyy-MM-dd`；null = 没有上限。 */
    val endDate: String? = null,
) {

    /**
     * 这一天要不要吃。
     *
     * 与后端 `doses_on` **逐条对齐**（见类注释里的那张表）。
     *
     * - 过了 [endDate] 就恒为 false（计划自动过期）；
     * - [intervalDays] 小于 1 时按 1 处理——**不能抛异常**：
     *   取模的除数是 0 会炸成 500，后端在库里也是这么兜的。
     */
    fun dosesOn(date: LocalDate): Boolean {
        val start = parseIsoDate(startDate)
        val end = parseIsoDate(endDate)
        if (start != null && date.isBefore(start)) return false
        if (end != null && date.isAfter(end)) return false
        return when (type) {
            RepeatType.DAILY -> true
            RepeatType.WEEKLY -> date.dayOfWeek.value in daysOfWeek
            RepeatType.INTERVAL -> {
                val anchor = start ?: return true
                val interval = if (intervalDays >= 1) intervalDays else 1
                ChronoUnit.DAYS.between(anchor, date) % interval == 0L
            }
        }
    }

    /**
     * 切换重复类型。
     *
     * 切到「每 N 天」时若还没有开始日期，就用 [anchorDate] 补上锚点——
     * 间隔的相位是从锚点算的：没有锚点，本地会退化成「每天」天天响
     * （`dosesOn` 的 interval 分支在无锚点时兜底为 true），
     * 后端也会拒（`interval 必须给出 start_date 作为锚点`）。
     *
     * 从别的类型切过来时，间隔天数取 **2**（后端要求 >= 2）。
     */
    fun asType(type: RepeatType, anchorDate: String): RepeatRule {
        val switched = if (type == RepeatType.INTERVAL && this.type != RepeatType.INTERVAL) {
            copy(type = type, intervalDays = 2, startDate = startDate ?: anchorDate)
        } else {
            copy(type = type)
        }
        return switched.normalized()
    }

    /**
     * 改开始日期。
     *
     * 结束日期早于新的开始日期时**钳到开始日期**——
     * 否则会留下「结束早于开始」这种后端拒（422）的规则，
     * 而本地已经把它存下来了：既同步不上去，也排不出闹钟。
     */
    fun withStartDate(startDate: String): RepeatRule {
        val clampedEnd = endDate?.let { if (it < startDate) startDate else it }
        return copy(startDate = startDate, endDate = clampedEnd).normalized()
    }

    /**
     * 归一化：把规则压成**唯一形态**。
     *
     * - DAILY / WEEKLY 的 `intervalDays` 恒 1（对这两种类型它只是占位）；
     * - INTERVAL 的 `daysOfWeek` 恒空；
     * - 星期按升序排（集合本身与顺序无关，但落盘/编码要一个稳定形态）。
     *
     * 比对本地与远端时**必须**比归一化后的结果。
     */
    fun normalized(): RepeatRule = when (type) {
        RepeatType.DAILY -> copy(daysOfWeek = emptySet(), intervalDays = 1)
        RepeatType.WEEKLY -> copy(daysOfWeek = daysOfWeek.sorted().toSet(), intervalDays = 1)
        RepeatType.INTERVAL -> copy(daysOfWeek = emptySet())
    }

    /**
     * 「≥ [from] 的第一个服药日」。
     *
     * **解析式算，不逐日扫**——逐日扫在间隔很大或者规则刚开始时会白跑很多天。
     *
     * | 类型 | 算法 |
     * |---|---|
     * | DAILY | 下限本身 |
     * | WEEKLY | 下限往后找第一个命中的星期（最多找 7 天） |
     * | INTERVAL | `锚点 + ceil((下限 - 锚点) / N) * N` |
     *
     * 返回 null 只在「这条规则不可能再命中」时：
     * 结束日已过 / WEEKLY 没选星期 / INTERVAL 的间隔小于 1 / 结束日早于开始日。
     *
     * ⚠️ **开始日在未来是合法的**（还没到开始日）：这时返回**开始日本身**
     * （相位按开始日对齐，不是按 [from]）。返回 null 会被上层当成
     * 「排不了闹钟」→ 撤闹钟 → 永远不响。
     */
    fun nextDoseOnOrAfter(from: LocalDate): LocalDate? {
        val start = parseIsoDate(startDate)
        val end = parseIsoDate(endDate)
        if (start != null && end != null && end.isBefore(start)) return null

        // 下限：开始日还没到就从开始日算起。
        val lower = if (start != null && start.isAfter(from)) start else from
        if (end != null && lower.isAfter(end)) return null

        val candidate = when (type) {
            RepeatType.DAILY -> lower

            RepeatType.WEEKLY -> {
                if (daysOfWeek.isEmpty()) return null
                var day = lower
                var found: LocalDate? = null
                // 7 天之内一定能碰上每个星期几一次。
                repeat(7) {
                    if (found == null && day.dayOfWeek.value in daysOfWeek) {
                        found = day
                    }
                    day = day.plusDays(1)
                }
                found ?: return null
            }

            RepeatType.INTERVAL -> {
                // 间隔小于 1 算不出相位——宁可说「排不了」也不要瞎报一个日期。
                if (intervalDays <= 0) return null
                val anchor = start ?: lower
                val step = intervalDays.toLong()
                val diff = ChronoUnit.DAYS.between(anchor, lower)
                val steps = if (diff <= 0L) 0L else ceilDiv(diff, step)
                anchor.plusDays(steps * step)
            }
        }

        // 算出来的日子已经过了结束日 → 这条规则不会再命中了。
        if (end != null && candidate.isAfter(end)) return null
        return candidate
    }

    /**
     * 紧凑编码（给闹钟的 PendingIntent extras 用）。
     *
     * 格式：`type|days|interval|start|end`，五段，`|` 分隔，空段 = null。
     * 例如 `d||1||`、`w|1,3,5|1||`、`i||2|2026-11-28|`。
     *
     * ⚠️ **必须带上开始日与结束日**：漏了结束日，用户改了结束日期就看不出
     * 规则变了 → 已过期的计划还在响。
     */
    fun key(): String {
        val normalized = normalized()
        val days = normalized.daysOfWeek.sorted().joinToString(",")
        return listOf(
            normalized.type.code,
            days,
            normalized.intervalDays.toString(),
            normalized.startDate.orEmpty(),
            normalized.endDate.orEmpty(),
        ).joinToString("|")
    }

    /** 中文描述：「每天」「每周一三五」「每 2 天」「每周一三五（至 2026-12-05）」。 */
    fun describe(): String {
        val normalized = normalized()
        val base = when (normalized.type) {
            RepeatType.DAILY -> "每天"
            RepeatType.WEEKLY -> if (normalized.daysOfWeek.isEmpty()) {
                "每周（未选择）"
            } else {
                "每周" + normalized.daysOfWeek.sorted().joinToString("") { day ->
                    WEEKDAY_NAMES.getOrElse(day) { "" }
                }
            }
            RepeatType.INTERVAL -> "每 ${normalized.intervalDays} 天"
        }
        val end = normalized.endDate
        return if (end.isNullOrBlank()) base else "$base（至 $end）"
    }

    companion object {
        /** ISO 星期编号 → 中文（1 = 周一 … 7 = 周日）。 */
        private val WEEKDAY_NAMES = listOf("", "一", "二", "三", "四", "五", "六", "日")

        /**
         * 解 [key] 编码出来的规则。
         *
         * **解不出来返回 null**（不是 [RepeatRule]）：解不出来时不能回退成
         * 「每天」——那会给非服药日排上闹钟，老人会被无关的提醒吵醒。
         *
         * 判为非法的情况：空串 / 段数不对 / 类型不认识 / 星期或间隔不是数字 /
         * WEEKLY 没选星期 / INTERVAL 的间隔小于 1 / 日期不是真实日期 /
         * 结束日早于开始日。
         */
        fun decode(key: String?): RepeatRule? {
            if (key.isNullOrBlank()) return null
            val parts = key.split("|")
            if (parts.size != 5) return null

            val type = when (parts[0]) {
                "d" -> RepeatType.DAILY
                "w" -> RepeatType.WEEKLY
                "i" -> RepeatType.INTERVAL
                else -> return null
            }

            val days = if (parts[1].isEmpty()) {
                emptySet()
            } else {
                parts[1].split(",")
                    .map { it.trim().toIntOrNull() ?: return null }
                    .toSet()
            }

            val interval = parts[2].trim().toIntOrNull() ?: return null

            val start = parts[3].trim().ifEmpty { null }
            val end = parts[4].trim().ifEmpty { null }
            // 日期必须是真实存在的日期（2026-02-30 不是日期）。
            if (start != null && parseIsoDate(start) == null) return null
            if (end != null && parseIsoDate(end) == null) return null
            if (start != null && end != null && end < start) return null

            // 星期只能是 1..7（与后端 `days_of_week 只能是 1..7` 一致）：
            // 越界的星期让这条规则**永远不命中**，却又看不出哪里不对。
            if (days.any { it !in 1..7 }) return null
            if (type == RepeatType.WEEKLY && days.isEmpty()) return null
            // 间隔天数必须 >= 2（与后端 `interval_days 必须 >= 2` 一致）。
            if (type == RepeatType.INTERVAL && interval < 2) return null

            // 解出来就归一化：归一化前后的形态不同 → 与远端比对会判成「漂移」，
            // 每 60 秒推一次 PUT，永远推不完。
            return RepeatRule(
                type = type,
                daysOfWeek = days,
                intervalDays = interval,
                startDate = start,
                endDate = end,
            ).normalized()
        }

        /**
         * 解析 `yyyy-MM-dd`。
         *
         * 解析不了就当作**没有边界**——宁可多提醒也不要漏
         * （与后端 `parse_iso_date` 同一套兜底）。
         */
        internal fun parseIsoDate(value: String?): LocalDate? {
            if (value.isNullOrBlank()) return null
            return runCatching { LocalDate.parse(value.trim()) }.getOrNull()
        }

        /** 向上取整的除法（两个正数）。 */
        private fun ceilDiv(a: Long, b: Long): Long = (a + b - 1) / b
    }
}
