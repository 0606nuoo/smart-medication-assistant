package com.smartmedication.assistant.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartmedication.assistant.SmaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 开机/改时间后的闹钟重建。
 *
 * **这一步不做，重启手机后就不再提醒**——系统的闹钟表在重启后是空的。
 *
 * 本地优先之后这里**只读本地库**：本地库就是事实来源，不需要网络，
 * 也就没有"重启时正好没网就一个闹钟都排不出来"的问题。
 *
 * 连带消失的还有两样东西：`goAsync()` 那 10 秒预算（以前要留给后端请求，
 * 得上 `withTimeout(8_000)` 兜住）和临时 `ApiClient`（用完必须 close，
 * 否则每次开机都漏一套线程池和连接池）。现在只剩一次本地磁盘读——毫秒级。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // 从容器里拿本地库与设置（一个存储一个主人）。
                val container = (appContext as? SmaApplication)?.container
                if (container != null) {
                    container.rescheduleAlarms()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
