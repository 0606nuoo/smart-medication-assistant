package com.smartmedication.assistant.data.net

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

/**
 * 「能不能连上后端」。
 *
 * 这个判断只有一个用途：**拍照核对那条路现在走不走得通**。
 *
 * ⚠️ 为什么不能只看「系统有没有网络」：
 * 走 `adb reverse` 隧道时（模拟器/真机联调的常态），**系统可以一个网络都没有**
 * （`dumpsys connectivity` → `Active default network: none`，网卡只有回环），
 * 但 App 通过设备侧回环照样连得上服务器——
 * 判成「没网」就会跳过拍照核对，防误服那道闸白没了。
 */
class BackendReachabilityTest {

    @Test
    fun `解析出地址与端口`() {
        val endpoint = BackendReachability.backendEndpoint("http://127.0.0.1:8000")

        assertEquals(BackendEndpoint(host = "127.0.0.1", port = 8000), endpoint)
    }

    @Test
    fun `https 缺端口按 443 算`() {
        val endpoint = BackendReachability.backendEndpoint("https://example.com")

        assertEquals(443, endpoint?.port)
    }

    @Test
    fun `http 缺端口按 80 算`() {
        val endpoint = BackendReachability.backendEndpoint("http://example.com")

        assertEquals(80, endpoint?.port)
    }

    @Test
    fun `解析不出来的地址没有终点`() {
        assertNull(BackendReachability.backendEndpoint("这不是一个地址"))
    }

    @Test
    fun `端口开着就是连得上`() = runBlocking {
        ServerSocket(0).use { server ->
            val port = server.localPort
            val reachability = BackendReachability("http://127.0.0.1:$port")

            assertTrue("开着就该连得上", reachability.canReach())
        }
    }

    @Test
    fun `端口关着就是连不上`() = runBlocking {
        // 先占一个端口再放掉：那个端口现在没人听 → 连不上。
        val port = ServerSocket(0).use { it.localPort }

        val reachability = BackendReachability("http://127.0.0.1:$port")

        assertFalse("没人监听就该连不上", reachability.canReach())
    }

    @Test
    fun `地址解析不出来时算连不上`() = runBlocking {
        val reachability = BackendReachability("这不是一个地址")

        assertFalse(reachability.canReach())
    }
}
