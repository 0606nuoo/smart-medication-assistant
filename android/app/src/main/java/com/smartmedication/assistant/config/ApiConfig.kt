package com.smartmedication.assistant.config

/**
 * 后端地址配置。
 *
 * 编译期常量，不随环境变化——这是**护栏测试**的前提：
 * `network_security_config.xml` 的明文豁免名单是按生产值判定的，
 * 如果地址能随手改，这条护栏就会在测试参数下自我循环、等于没有。
 *
 * - 模拟器：`10.0.2.2` 是 Android 模拟器里宿主机的回环别名。
 * - 真机：`adb reverse tcp:8000 tcp:8000` 把宿主端口转进设备，
 *   然后把地址换成 `http://127.0.0.1:8000`。
 * - 直接改成宿主局域网 IP（如 192.168.1.5）**走不通**：那个地址不在
 *   明文豁免名单里，Android 9+ 会拒绝该明文请求。
 */
object ApiConfig {
    const val BASE_URL: String = "http://10.0.2.2:8000"

    /**
     * 允许明文访问的主机，必须与 `res/xml/network_security_config.xml`
     * 的 `domain-config` 名单**逐字相等**。有一条 JVM 测试盯着这件事。
     */
    val CLEARTEXT_ALLOWED_HOSTS: Set<String> = setOf("10.0.2.2", "localhost", "127.0.0.1")
}
