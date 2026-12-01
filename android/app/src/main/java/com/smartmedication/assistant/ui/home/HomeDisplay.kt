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
