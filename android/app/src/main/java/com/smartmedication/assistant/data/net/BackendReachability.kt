package com.smartmedication.assistant.data.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * 后端地址（`host` + `port`）。
 *
 * 抽成数据类是为了**能在 JVM 单测里直接比**——
 * `InetSocketAddress` 会把主机名解析成 IP，断言起来不方便。
 */
data class BackendEndpoint(val host: String, val port: Int)

/**
 * 「能不能连上后端」。
 *
 * 这个判断只有一个用途：**拍照核对那条路现在走不走得通**。
 *
 * ⚠️ **为什么不能只看「系统有没有网络」**：
 * 走 `adb reverse` 隧道时（模拟器 / 真机联调的常态），**系统可以一个网络都没有**
 * （`dumpsys connectivity` → `Active default network: none`，网卡只有回环），
 * 但 App 通过设备侧回环照样连得上服务器——同步正常、记录照常上传。
 * 那种情况下判成「没网」，就会**跳过拍照核对**，
 * 防误服那道闸（照片是防误服最可靠的一道闸）白没了。
 *
 * 同理，流量走代理 / VPN 而系统没给出默认网络时，也会误判。
 *
 * 所以：**系统有网**或**后端连得上**，就算「有网」。
 *
 * ## 探测方式
 *
 * 一次 **TCP 连接**（不是 HTTP 请求）：快、便宜、不碰业务数据。
 * 只连**构建期定死的后端地址**（`ApiConfig.BASE_URL`）——
 * 不引入第二个地址来源，也不绕过后端去连 AI 上游
 * （AI 由后端转发，客户端压根不直连模型）。
 */
class BackendReachability(
    baseUrl: String,
    private val timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
) : BackendConnectivity {

    /** 解析不出来就当连不上（连「哪里」都不知道，当然连不上）。 */
    private val endpoint: BackendEndpoint? = backendEndpoint(baseUrl)

    /**
     * 连得上吗？
     *
     * **阻塞调用，必须在 IO 线程**（`Socket.connect` 会等到连上或超时）。
     */
    override suspend fun canReach(): Boolean {
        val target = endpoint ?: return false
        return withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(target.host, target.port), timeoutMillis)
                    true
                }
            }.getOrDefault(false)
        }
    }

    companion object {

        /**
         * 探测超时（毫秒）。
         *
         * 只在「系统说没网」时才会用到（系统说有网就直接信，不探测）。
         * 隧道 / 回环是毫秒级连上；真断网时靠这个超时兜住，
         * 不让老人对着一个转圈的按钮干等。
         */
        const val DEFAULT_TIMEOUT_MILLIS = 1_500

        /**
         * 从后端地址解析出 host + port（**纯函数**，可 JVM 单测）。
         *
         * 端口缺省按协议走：https → 443，其余 → 80。
         * 解析不出来（没有 host、不是合法 URI）返回 null。
         */
        fun backendEndpoint(baseUrl: String): BackendEndpoint? {
            val uri = runCatching { URI(baseUrl) }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            val port = when {
                uri.port > 0 -> uri.port
                uri.scheme.equals("https", ignoreCase = true) -> 443
                else -> 80
            }
            return BackendEndpoint(host = host, port = port)
        }
    }
}
