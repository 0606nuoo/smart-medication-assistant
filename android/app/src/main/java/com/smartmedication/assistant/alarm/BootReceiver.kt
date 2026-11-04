package com.smartmedication.assistant.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.remote.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.logging.Level
import java.util.logging.Logger

/**
 * 开机/改时间后的闹钟重建。
 *
 * **这一步不做，重启手机后就不再提醒**——系统的闹钟表在重启后是空的。
 *
 * 顺序很重要：**先用本地快照排上闹钟，再去后端刷新**。
 * 反过来的话，重启时正好没网就一个闹钟都排不出来，
 * 而"今天要吃药"这件事不会因为没网就可以不提醒。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val store = SettingsStore(appContext)
            // 先兜底：按上次知道的计划排上闹钟。
            runCatching { ReminderSync.rescheduleFromCache(appContext, store) }

            // 再刷新：拿到最新计划后重排一遍。
            // goAsync() 只有约 10 秒预算，比 ApiClient 的 15 秒超时短——
            // 不兜住会触发 "Timeout of broadcast"，甚至开机 ANR。
            val client = ApiClient()
            try {
                withTimeout(REFRESH_TIMEOUT_MILLIS) {
                    ReminderSync.sync(appContext, client, store)
                }
            } catch (e: Exception) {
                // 网络不通就先用缓存排的：宁可晚提醒，也不要不提醒。
                LOGGER.log(Level.WARNING, "刷新服药提醒闹钟失败（已用本地快照兜底）", e)
            } finally {
                // 临时建的 client 只归这里所有，用完必须关——
                // 否则每次开机都泄漏一个线程池和连接池。
                client.close()
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val LOGGER: Logger = Logger.getLogger("SmaBoot")

        /** 广播的预算约 10 秒，这里留出余量。 */
        private const val REFRESH_TIMEOUT_MILLIS = 8_000L

        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
