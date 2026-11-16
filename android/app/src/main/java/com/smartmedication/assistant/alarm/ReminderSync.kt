package com.smartmedication.assistant.alarm

import android.content.Context
import com.smartmedication.assistant.data.local.LocalStore
import com.smartmedication.assistant.data.prefs.SettingsStore

/**
 * 从**本地库**排闹钟。
 *
 * 闹钟是本地计划库的本地投影，所以**每次计划变动都要重新排**。
 * 只排一次的话，"改了时间还按老时间响"、"删了计划还在响"都是必然的。
 *
 * 以前这里要从后端拉计划（再存一份 `cached_plans` 快照当断网兜底）。
 * 本地优先之后**不需要了**：本地库自己就是最新的，断网时也排得出来。
 * 闹钟链路里**没有网络**。
 */
object ReminderSync {

    /**
     * 按本地库里的计划排好闹钟。
     *
     * **不碰网络**：进程启动、开机重建、计划改动都用它。
     */
    suspend fun rescheduleFromLocal(context: Context, local: LocalStore, settings: SettingsStore) {
        // 本地一条计划都没有时，`rescheduleAll(emptyList())` 会把残留的闹钟撤掉——
        // 删了最后一条计划，就不该再响。
        ReminderScheduler(context, settings).rescheduleAll(local.alarmSnapshots())
    }
}
