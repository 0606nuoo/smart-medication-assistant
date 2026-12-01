package com.smartmedication.assistant.config

import com.smartmedication.assistant.BuildConfig

/**
 * 后端地址配置。
 *
 * 地址在**构建期**定下来（`BuildConfig.API_BASE_URL`，默认 `http://10.0.2.2:8000`，
 * 可用 `-Psma.apiBaseUrl=...` 覆盖），不在运行时随环境漂移——
 * 这是**护栏测试**的前提：`network_security_config.xml` 的明文豁免名单是按
 * 实际构建出来的地址判定的，地址能随手改，这条护栏就形同虚设。
 *
 * - 模拟器：`10.0.2.2` 是 Android 模拟器里宿主机的回环别名。
 * - 真机：`adb reverse tcp:8000 tcp:8000` 把宿主端口转进设备，
 *   然后用 `-Psma.apiBaseUrl=http://127.0.0.1:8000` 构建。
 * - 直接改成宿主局域网 IP（如 192.168.1.5）**走不通**：那个地址不在
 *   明文豁免名单里，Android 9+ 会拒绝该明文请求。
 * - **发布包烧的是 Tailscale 地址**（`100.73.24.49`）：校园网给的是 DHCP 租约，
 *   IP 会变，而且校园 WLAN 通常开客户端隔离，手机直连笔记本根本连不上；
 *   Tailscale 的地址属于账号、长期不变，还穿得过去 NAT。
 */
object ApiConfig {
    val BASE_URL: String = BuildConfig.API_BASE_URL

    /**
     * 允许明文访问的主机，必须与 `res/xml/network_security_config.xml`
     * 的 `domain-config` 名单**逐字相等**。有一条 JVM 测试盯着这件事。
     *
     * ⚠️ 名单是**钉死的**：三个仅开发期可达的回环地址 + **恰好一个**后端地址。
     * 换后端地址是「换」这一个，不是「加」——明文豁免开一个主机，
     * 等于给那个主机的**全部**流量开明文，而服药记录是健康数据。
     */
    val CLEARTEXT_ALLOWED_HOSTS: Set<String> =
        setOf("10.0.2.2", "localhost", "127.0.0.1", "100.73.24.49")
}
