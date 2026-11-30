package com.smartmedication.assistant.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 首页「今日服药计划」的一行，**现在能不能点进提醒页**。
 *
 * 三个状态：
 * - [DoseWindowState.WITHIN]：在窗口内 → 进提醒页；
 * - [DoseWindowState.TOO_EARLY]：还没到时间 → 弹提示条，不进；
 * - [DoseWindowState.TOO_LATE]：已经过了时间 → 弹提示条，不进。
 *
 * ## 窗口为什么是「提前 30 分钟 ~ 晚 60 分钟」
 *
 * 提前半小时：老人得有时间找到药、摆好药、拍照。点进来却发现还没到点，
 * 那是白跑一趟。
 *
 * 晚一小时：老人偶尔会晚一点才吃（饭后、忘了带药、等家人回来）。
 * 刚过点就挡住，是替老人断言"这一顿不用吃了"——那是一句假事实。
 *
 * ## 时刻锚定到**这一行所属的那一天**
 *
 * 首页这一行代表的是**列表算出来那天的那一顿**，不是「离现在最近的那一顿」。
 * 所以判定必须锚到 [stateOf] 的 `date` 参数，不能锚到 `now.toLocalDate()`。
 *
 * 反例（锚错的后果）：计划 `23:50`、现在是次日 `00:20`。
 * 若锚到「最近的一次过去」，会把昨天 23:50 那顿算成「晚了 30 分钟 → 可进」，
 * 等于允许提前 23 小时进提醒页；而列表里这一行其实是**今天晚上 23:50** 那一顿，
 * 离现在还有 23.5 小时——**根本还没到点**。
 *
 * 所以锚点是「列表计算日」：列表 = 今天时，这一行就是今天的 23:50（还没到点）；
 * 前台跨零点没重算、列表还是昨天时，这一行是昨天 23:50（晚了 30 分钟）。
 * 两种情况用同一个 `date` 参数就都对了。
 */
enum class DoseWindowState {
    /** 在窗口内：可以进提醒页。 */
    WITHIN,

    /** 还没到时间。 */
    TOO_EARLY,

    /** 已经过了时间。 */
    TOO_LATE,

    /**
     * **这一行属于过去的日子**（列表没重算，App 停在前台跨过了零点）。
     *
     * 跟 [TOO_LATE] 是两件事：[TOO_LATE] 是「今天这一顿过了时间」，
     * 这一刻是「**昨天**那一顿还没处理」。
     */
    EXPIRED,
}

/**
 * 首页点计划行的**时间闸门**。
 *
 * 与 [TodayPlanner] 是两件事：
 * - `TodayPlanner` 管「今天该吃哪些、下一顿是哪一顿」；
 * - 这里管「现在能不能点开这一顿」。
 *
 * 所以单独一个文件，不塞进 `TodayPlanner`。
 */
object DoseWindow {

    /** 提前多少分钟可以点进去（分钟）。 */
    const val EARLY_MINUTES = 30

    /**
     * 晚多少分钟还可以点进去（分钟）。
     *
     * ⚠️ **与 [TodayPlanner.MISSED_DOSE_GRACE_MINUTES] 同值，但不是同一件事**：
     * 那是「过了多久算**漏服**」（`isMissed`），这个是「过了多久**首页点不进**」。
     * 两者恰好同值纯属巧合 —— 各自定义，不要互相引用：
     * 引用会把两个语义绑死，将来调了漏服宽限期，首页闸门会跟着变，
     * 而没人想让它变。
     *
     * 但**生效时刻必须对齐**：`isMissed` 判漏服用的是
     * `!now.isBefore(scheduledAt + 60min)`——恰好 +60 分就已经是「待确认」了。
     * 闸门若把 +60 分还算「可进」，列表上写着「待确认」的行却能点进去，
     * 两个语义打架。所以下面用 `now.isBefore(closeAt)`，+60 分整即 `TOO_LATE`。
     */
    const val LATE_MINUTES = 60

    /**
     * 判定某一行现在能不能点。
     *
     * @param planTime 计划时刻。老数据可能是 `"9:00"`，会先补零；非法值**放行**。
     * @param date 这一行属于哪一天 —— **列表计算时的「今天」**，不是点击时的今天。
     * @param now 点击那一刻的当前时刻。
     */
    fun stateOf(planTime: String, date: LocalDate, now: LocalDateTime): DoseWindowState {
        // ⚠️ **过去日期的行直接作废**。
        //
        // 首页的列表是按「列表计算那天」算的；App 停在前台跨过零点时，
        // 列表还停在昨天。这时点昨天 23:50 那一行 ——
        // 提醒页会按**当前**日期（今天）写服药记录、按今天标记闹钟已处理，
        // 结果是**昨天那顿被记到今天**，而今天 23:50 那顿被跳过。
        // 一顿药记错日期，漏服判定与「今天已处理」全乱。
        //
        // 所以这里先判日期，再判时刻 —— **宁可拒绝，不能记错**。
        if (date.isBefore(now.toLocalDate())) return DoseWindowState.EXPIRED

        // 非法时间（老库里可能是 `""`）排不了闹钟，也无从判窗口 → **放行**。
        // 挡着老人只会给出一句没有主语的话（「还没到  的服药时间」），
        // 而提醒页自己会显示「时间未设置」，说清楚了问题在哪。
        val normalized = TimeFormat.normalize(planTime) ?: return DoseWindowState.WITHIN

        // 锚定到这一行所属的那一天——与 TodayPlanner.isMissed 同一套锚定。
        val scheduledAt = LocalDateTime.of(date, LocalTime.parse(normalized))
        val openAt = scheduledAt.minusMinutes(EARLY_MINUTES.toLong())
        val closeAt = scheduledAt.plusMinutes(LATE_MINUTES.toLong())
        return when {
            now.isBefore(openAt) -> DoseWindowState.TOO_EARLY
            // 恰好 +60 分整 → TOO_LATE（与 isMissed 判漏服同刻，见 LATE_MINUTES 的注释）
            now.isBefore(closeAt) -> DoseWindowState.WITHIN
            else -> DoseWindowState.TOO_LATE
        }
    }

    /** 便捷重载：按 [now] 的当天算（列表刚算出来时二者一致）。 */
    fun stateOf(planTime: String, now: LocalDateTime): DoseWindowState =
        stateOf(planTime, now.toLocalDate(), now)
}
