package com.smartmedication.assistant

import android.app.Application
import com.smartmedication.assistant.alarm.NotificationHelper
import com.smartmedication.assistant.alarm.ReminderSync
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SmaApplication : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // 通知渠道要在发通知之前就建好。
        NotificationHelper.createChannel(this)

        // 闹钟是后端数据的本地投影：每次进程启动都重新排一遍，
        // 保证"改了计划但没回到 App"的情况不会漏。
        // 先用本地快照兜底、再去后端刷新：启动时正好没网也不至于一个提醒都没有。
        appScope.launch {
            val store = SettingsStore(this@SmaApplication)
            runCatching { ReminderSync.rescheduleFromCache(this@SmaApplication, store) }
            runCatching { ReminderSync.sync(this@SmaApplication, container.apiClient, store) }
        }
    }
}
