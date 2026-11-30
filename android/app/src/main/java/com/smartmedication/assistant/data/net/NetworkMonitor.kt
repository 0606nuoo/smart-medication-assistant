package com.smartmedication.assistant.data.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * 现在有没有网。
 *
 * 只回答这一件事：提醒页的「已服用」要靠它决定
 * 是**进拍照核对页**还是**直接确认**。
 *
 * 抽成接口是为了 JVM 单测能换掉真的 [ConnectivityManager]——
 * 它要 Context，单元测试里起不来。
 */
interface NetworkMonitor {
    /** 当前有没有可用的网络。 */
    fun isOnline(): Boolean
}

/**
 * 用系统的 [ConnectivityManager] 查。
 *
 * 判据是 [NetworkCapabilities.NET_CAPABILITY_INTERNET]（这个网络**声称**能上网），
 * **不是** `VALIDATED`（系统真的验证过能连出去）。
 *
 * 为什么不用更严的那个：这里只决定"要不要走拍照核对"，
 * 判得太严会把"连着 Wi-Fi 但没网"也当成离线 →
 * **跳过拍照核对** → 防误服的那道闸白没了。
 * 真断了核对页会失败，而核对页本来就有例外入口
 * 「无法核对，直接标记已服用」兜底，不会是死路。
 */
class AndroidNetworkMonitor(context: Context) : NetworkMonitor {

    private val appContext: Context = context.applicationContext

    override fun isOnline(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
