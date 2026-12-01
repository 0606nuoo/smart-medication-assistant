package com.smartmedication.assistant.ui.settings

import com.smartmedication.assistant.data.sync.SyncStatus

/**
 * 设置页「立即同步」那一行的文案与可点性（**纯函数**）。
 *
 * 抽出来是为了能在 JVM 单测里钉住它们：
 * 这些话是给老人看的，写错了没人会拦。
 */

/**
 * 「立即同步」那一行的副标题。
 *
 * ⚠️ **「正在同步…」优先于「N 项待同步」**：老人点了按钮之后，
 * 他关心的是"现在在干什么"，不是"还剩几项"。
 */
fun syncRowSubtitle(syncStatus: SyncStatus): String = when {
    syncStatus.running -> "正在同步…"
    syncStatus.pendingCount > 0 -> "${syncStatus.pendingCount} 项待同步"
    else -> "已全部同步"
}

/**
 * 「立即同步」那一行现在能不能点。
 *
 * ⚠️ 正在同步的那一瞬间再点一次 = 并发跑两轮同步：
 * 白打后端，还可能让「待同步」计数闪一下。
 */
fun canTriggerSync(syncStatus: SyncStatus): Boolean = !syncStatus.running
