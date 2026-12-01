package com.smartmedication.assistant.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 首页的**结构护栏**。
 *
 * 首页**不挂顶部标题栏**（「智能服药助手」那行字）：它占的是老人的一屏，
 * 而首页要说的话是「下一顿什么时候吃」。同理，首页自己不再套一层 Scaffold——
 * 状态栏留白由 `SmaApp` 那个最外层的 Scaffold 负责，多套一层就多一层 inset。
 *
 * 这两条钉在**源码**上：仪器测试喂的是 `HomeContent`（内容组合子），
 * 标题栏当年挂在 `HomeScreen` 的 Scaffold 上——拿 `HomeContent` 去断言
 * 「标题不存在」，改之前改之后都过，是条不会红的假护栏。
 */
class HomeScreenGuardTest {

    private val source: String by lazy {
        File(
            findModuleDir(),
            "src/main/java/com/smartmedication/assistant/ui/home/HomeScreen.kt",
        ).readText()
    }

    private fun findModuleDir(): File {
        var dir = File(System.getProperty("user.dir") ?: error("没有 user.dir")).absoluteFile
        while (true) {
            if (File(dir, "src/main/AndroidManifest.xml").exists()) return dir
            dir = dir.parentFile ?: error("找不到模块目录（含 src/main/AndroidManifest.xml）")
        }
    }

    @Test
    fun `首页不挂顶部标题栏`() {
        assertFalse(
            "首页不要 TopAppBar：那行「智能服药助手」占的是老人的一屏",
            source.contains("TopAppBar"),
        )
    }

    @Test
    fun `首页自己不套 Scaffold`() {
        assertFalse(
            "首页不要自己套 Scaffold：状态栏留白由 SmaApp 那个最外层的 Scaffold 负责",
            source.contains("Scaffold("),
        )
    }

    /**
     * 首页要有「开启提醒」的入口。
     *
     * 通知权限改成**上下文触发**之后（不再一进 App 就弹系统框），
     * 未授权时 `NotificationHelper.showReminder` 会**静默跳过**——
     * 老人开了 App 也收不到提醒，整个 App 就没用了。
     * 所以这个入口是「不弹窗」的必要配套，不是可选项。
     */
    @Test
    fun `首页要有开启提醒的入口`() {
        assertTrue(
            "首页要有「开启提醒」入口：通知没授权时通知会被静默跳过",
            source.contains("开启提醒"),
        )
    }

    @Test
    fun `服药记录排在今日服药计划与服药计划之间`() {        val today = source.indexOf("header = \"今日服药计划\"")
        val records = source.indexOf("title = \"服药记录\"")
        val plans = source.indexOf("title = \"服药计划\"")

        assertTrue("首页要有「今日服药计划」分组", today >= 0)
        assertTrue("首页要有「服药记录」入口", records >= 0)
        assertTrue("首页要有「服药计划」入口", plans >= 0)
        assertTrue(
            "「服药记录」要在「今日服药计划」下面",
            today < records,
        )
        assertTrue(
            "「服药记录」要在「服药计划」上面",
            records < plans,
        )
    }
}
