package com.smartmedication.assistant.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.sync.SyncResult
import com.smartmedication.assistant.data.sync.SyncStatus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 设置页的 ViewModel。
 *
 * 设置页以前自己 `new SettingsStore(context)`——**一个存储一个主人**，
 * 现在统一由容器创建、ViewModel 读它。
 */
class SettingsViewModel(
    private val settingsStore: SettingsStore,
    /** 闹钟调度器由容器创建，界面不自己 new（一个存储一个主人）。 */
    private val reminderScheduler: ReminderScheduler,
    val syncStatus: StateFlow<SyncStatus>,
    private val syncNow: suspend () -> SyncResult,
) : ViewModel() {

    /** 是否拿到了精确闹钟权限（Android 12+）。 */
    fun canScheduleExactAlarms(): Boolean = reminderScheduler.canScheduleExactAlarms()

    /** 字号档位（百分比）。 */
    val fontScalePercent: StateFlow<Int> = settingsStore.fontScalePercentFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 100)

    /** 稍后提醒的分钟数。 */
    val snoozeMinutes: StateFlow<Int> = settingsStore.snoozeMinutesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 10)

    /** 提醒总开关。 */
    val remindersEnabled: StateFlow<Boolean> = settingsStore.remindersEnabledFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setFontScalePercent(percent: Int) {
        viewModelScope.launch { settingsStore.setFontScalePercent(percent) }
    }

    fun setSnoozeMinutes(minutes: Int) {
        viewModelScope.launch { settingsStore.setSnoozeMinutes(minutes) }
    }

    fun setRemindersEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setRemindersEnabled(enabled) }
    }

    /** 手动同步一次（设置页的「立即同步」）。 */
    suspend fun sync(): SyncResult = syncNow()
}
