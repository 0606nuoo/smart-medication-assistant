package com.smartmedication.assistant.ui.home

/**
 * 首页上「这一顿是几点」的两句文案（**纯函数**）。
 *
 * 抽出来是为了能在 JVM 单测里钉住它们：
 * 这些话是给老人看的，写错了没人会拦。
 *
 * 两句文案共用同一个约定：**`delayedTime` 为 null = 这一顿没被推迟**。
 */

/**
 * 界面上显示的时刻：推延过就显示**推延后**的（08:10），没推延就显示原定的（08:00）。
 */
fun displayDoseTime(scheduledTime: String, delayedTime: String?): String =
    delayedTime ?: scheduledTime

/**
 * 「原定 08:00 · 已推迟」；没推延就没有这行（返回 null）。
 *
 * 有了它，老人一眼能看出「不是 08:00 了，是我自己推迟的」——
 * 而不是以为 App 记错了时间。
 */
fun delayedHint(scheduledTime: String, delayedTime: String?): String? =
    if (delayedTime == null) null else "原定 $scheduledTime · 已推迟"

/**
 * 「今日服药计划」为空时的**两种**情况。
 *
 * ⚠️ **「没有计划」和「今天不是服药日」是两件事**：
 *
 * - 没有计划 → 老人该去**建一个**（要给出可点的入口）；
 * - 今天不是服药日 → 老人该知道「**今天不用吃**，下次是几号」
 *   （给「添加」是错的引导）。
 *
 * 混成一句「今日暂无计划」= 替老人断言了一件没确定的事——
 * 而且原来那行写着「在「服药计划」里添加」却**不可点**，
 * 真正的入口在下面另一张卡：第一次用的老人根本不知道要点哪里。
 */
enum class TodayEmptyState {
    /** 一条计划都没有。 */
    NO_PLANS,

    /** 有计划，但今天不是服药日（每周几 / 每 N 天的规则）。 */
    NOT_A_DOSE_DAY,
}

/**
 * 今天为什么没有计划。
 *
 * @param hasPlans 本地库里有没有计划（不管今天吃不吃）。
 * @param nextDoseDate 下一次服药的日期（`yyyy-MM-dd`）；null = 没有下一次。
 */
fun todayEmptyState(hasPlans: Boolean, nextDoseDate: String?): TodayEmptyState =
    if (hasPlans) TodayEmptyState.NOT_A_DOSE_DAY else TodayEmptyState.NO_PLANS

/** 空态的主标题。 */
fun todayEmptyTitle(state: TodayEmptyState): String = when (state) {
    TodayEmptyState.NO_PLANS -> "先添加一条计划"
    TodayEmptyState.NOT_A_DOSE_DAY -> "今天不是服药日"
}

/**
 * 空态的副标题。
 *
 * ⚠️ 「今天不是服药日」时**必须给出下一次的日期**：
 * 老人既要知道今天不用吃，也要知道下次是几号。
 */
fun todayEmptySubtitle(state: TodayEmptyState, nextDoseDate: String?): String =
    when (state) {
        TodayEmptyState.NO_PLANS -> "点下面「添加服药计划」新建一个"
        TodayEmptyState.NOT_A_DOSE_DAY ->
            if (nextDoseDate != null) {
                "下一次服药：${formatMonthDay(nextDoseDate)}"
            } else {
                "今天不用吃药"
            }
    }

/**
 * 空态要不要给一颗**可点**的入口。
 *
 * ⚠️ 只有「没有计划」才给：计划已经有了还让老人去添加，是错的引导。
 */
fun todayEmptyAction(state: TodayEmptyState): TodayEmptyAction? =
    if (state == TodayEmptyState.NO_PLANS) {
        TodayEmptyAction(label = "添加服药计划")
    } else {
        null
    }

/** 空态里那颗可点按钮。 */
data class TodayEmptyAction(val label: String)

/**
 * 「下一次服药」卡在**没有下一顿**时的大标题。
 *
 * ⚠️ 一条计划都没有时要说「还没有计划」——那是事实；
 * 说成「今天不用吃」是在暗示"药已经安排好了"，而其实根本没安排。
 */
fun nextDoseCardTitle(hasPlans: Boolean): String =
    if (hasPlans) "今天不用吃药" else "还没有服药计划"

/**
 * 「下一次服药」卡的副标题；null = 没有副标题。
 *
 * ⚠️ **一条计划都没有时要说清"接下来会怎样"**：
 * 只说「还没有服药计划」，老人不知道添一条就能看到下一顿。
 */
fun nextDoseCardSubtitle(hasPlans: Boolean): String? =
    if (hasPlans) null else "添加计划后就会显示下一顿"

/**
 * 「下一次服药」卡上那句「入口在下面」的引导。
 *
 * 这张卡**整体不可点**（入口统一到「今日服药计划」的行，那行带时间闸门）。
 * 不说清楚去哪点，老人对着这张卡按半天什么也不会发生。
 */
fun nextDoseCardGuide(): String = "在下面「今日服药计划」里点那一行进入"

// ---------- 「开启提醒」入口（通知权限改成上下文触发后的配套） ----------

/**
 * 「开启提醒」入口的标题。
 *
 * 通知权限**不再一进 App 就弹**（那是在老人还没看清这个 App 是干什么的时候
 * 先拦一道墙）。改成上下文触发 → 就必须在首页给一个显眼的入口，
 * 否则未授权时通知会被**静默跳过**，老人开了 App 也收不到提醒。
 */
fun notificationPromptTitle(): String = "开启提醒"

/**
 * 「开启提醒」入口的说明。
 *
 * ⚠️ **要说不开启的后果**：只写「开启提醒」四个字，
 * 老人会当成一条可有可无的建议划过去。
 */
fun notificationPromptSubtitle(): String = "收不到通知，就没人按时提醒你吃药"

/** 「开启提醒」那颗按钮上的字。 */
fun notificationPromptAction(): String = "开启"

/**
 * `yyyy-MM-dd` → 「12月2日」。
 *
 * 老人不看「2026-12-02」，看「12月2日」。
 */
fun formatMonthDay(date: String): String {
    val parts = date.split("-")
    if (parts.size < 3) return date
    val month = parts[1].trimStart('0').toIntOrNull() ?: return date
    val day = parts[2].trimStart('0').toIntOrNull() ?: return date
    return "${month}月${day}日"
}
