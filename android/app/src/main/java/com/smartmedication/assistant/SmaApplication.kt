package com.smartmedication.assistant

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.smartmedication.assistant.alarm.NotificationHelper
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

        appScope.launch {
            // 闹钟是**本地计划库**的投影：每次进程启动都重新排一遍，
            // 保证"改了计划但没回到 App"的情况不会漏。
            // 本地库就是事实来源——**不需要网络**，断网也能排上闹钟。
            runCatching { container.rescheduleAlarms() }
            // 排完闹钟再同步：同步是"锦上添花"，提醒是"到点必响"。
            container.requestSync()
        }

        registerNetworkCallback()
    }

    /**
     * 网络恢复时同步一次。
     *
     * 本地优先之后，网络回来的那一刻最该做的事就是**把刚才攒下的改动推上去**——
     * 否则用户会看到"还有 N 项没同步"一直挂着。
     */
    private fun registerNetworkCallback() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        runCatching {
            manager.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        container.requestSync()
                    }
                }
            )
        }
    }
}
