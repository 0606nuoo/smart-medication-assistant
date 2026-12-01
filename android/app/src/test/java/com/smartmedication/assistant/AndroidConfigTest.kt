package com.smartmedication.assistant

import com.smartmedication.assistant.config.ApiConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Android 静态配置的护栏测试。
 *
 * 沿用 Flutter 时代的客户端里那几条护栏：
 * 明文豁免名单不能被随手放宽，`INTERNET` 必须真在 main manifest 里，
 * baseUrl 的主机必须落在豁免名单里。改这些配置而不改测试，等于悄悄拆掉了防线。
 */
class AndroidConfigTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private val moduleDir: File = findModuleDir()

    private fun findModuleDir(): File {
        var dir = File(System.getProperty("user.dir") ?: error("没有 user.dir")).absoluteFile
        while (true) {
            if (File(dir, "src/main/AndroidManifest.xml").exists()) return dir
            dir = dir.parentFile ?: error("找不到模块目录（含 src/main/AndroidManifest.xml）")
        }
    }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)

    private val manifestFile: File get() = File(moduleDir, "src/main/AndroidManifest.xml")
    private val networkSecurityFile: File
        get() = File(moduleDir, "src/main/res/xml/network_security_config.xml")

    @Test
    fun `main manifest 声明了 INTERNET 权限`() {
        val doc = parseXml(manifestFile)
        // manifest 的**元素**不带命名空间，只有属性用 android: 前缀。
        val permissions = doc.getElementsByTagName("uses-permission")
        val names = (0 until permissions.length).map { i ->
            (permissions.item(i) as Element).getAttributeNS(androidNs, "name")
        }

        assertTrue(
            "main manifest 必须声明 INTERNET：只写在 src/debug 不会进 release 包",
            names.contains("android.permission.INTERNET"),
        )
    }

    @Test
    fun `main manifest 没有全局放开明文`() {
        val text = manifestFile.readText()

        assertFalse(
            "不允许 usesCleartextTraffic=true：服药类 App 的数据不能全局走明文",
            text.contains("usesCleartextTraffic"),
        )
        assertTrue(
            "manifest 必须引用 network_security_config",
            text.contains("@xml/network_security_config"),
        )
    }

    @Test
    fun `网络策略默认拒绝明文`() {
        val doc = parseXml(networkSecurityFile)
        val baseConfigs = doc.getElementsByTagName("base-config")

        assertTrue("必须有 base-config", baseConfigs.length >= 1)
        val permitted = (0 until baseConfigs.length).map { i ->
            (baseConfigs.item(i) as Element).getAttribute("cleartextTrafficPermitted")
        }
        assertEquals(listOf("false"), permitted)
    }

    /**
     * 读出 XML 里**真正豁免明文**的主机集合。
     *
     * 只看 `cleartextTrafficPermitted="true"` 的块 —— 写 `false` 的块不在豁免名单里。
     */
    private fun allowedCleartextDomains(): Set<String> {
        val doc = parseXml(networkSecurityFile)
        val domainConfigs = doc.getElementsByTagName("domain-config")
        assertTrue("至少要有一个开发期明文豁免块", domainConfigs.length >= 1)

        val allowedDomains = mutableSetOf<String>()
        for (i in 0 until domainConfigs.length) {
            val block = domainConfigs.item(i) as Element
            if (block.getAttribute("cleartextTrafficPermitted") != "true") continue

            val domains = block.getElementsByTagName("domain")
            for (j in 0 until domains.length) {
                val domain = domains.item(j) as Element
                assertEquals(
                    "豁免块里的域名不允许带 includeSubdomains",
                    "false",
                    domain.getAttribute("includeSubdomains"),
                )
                allowedDomains += domain.textContent.trim()
            }
        }
        return allowedDomains
    }

    /**
     * 豁免名单与 [ApiConfig.CLEARTEXT_ALLOWED_HOSTS] **逐字相等**。
     *
     * 两边各写一份就会漂：改了 Kotlin 忘了改 XML（或反过来），
     * 明文请求在真机上被系统悄悄拒掉，界面只显示「网络连接失败」。
     */
    @Test
    fun `明文豁免名单与 ApiConfig 逐字相等`() {
        assertEquals(ApiConfig.CLEARTEXT_ALLOWED_HOSTS, allowedCleartextDomains())
    }

    /**
     * 名单的**构成**是钉死的：三个仅开发期可达的回环地址 + **恰好一个**后端地址。
     *
     * ⚠️ 这条是「不能随手放宽明文」的护栏：多写一个域名进去，
     * 就等于给那个主机的**全部**流量开了明文——而服药记录是健康数据。
     * 要换后端地址时，名单里的那一个也要**换**（不是加）。
     */
    @Test
    fun `明文豁免名单只有三个回环地址加一个后端地址`() {
        val domains = allowedCleartextDomains()
        val loopback = setOf("10.0.2.2", "localhost", "127.0.0.1")

        assertTrue(
            "三个回环地址必须都在：模拟器 10.0.2.2、adb reverse 用的 127.0.0.1/localhost",
            domains.containsAll(loopback),
        )
        assertEquals(
            "除三个回环地址外只允许再有一个后端地址（换地址是「换」不是「加」）",
            setOf("100.73.24.49"),
            domains - loopback,
        )
    }

    @Test
    fun `baseUrl 的主机必须在明文豁免名单里`() {
        val host = URI(ApiConfig.BASE_URL).host

        assertTrue(
            "baseUrl 的主机 $host 不在明文豁免名单 ${ApiConfig.CLEARTEXT_ALLOWED_HOSTS} 里，" +
                "Android 9+ 会拒绝该明文请求",
            ApiConfig.CLEARTEXT_ALLOWED_HOSTS.contains(host),
        )
    }
}
