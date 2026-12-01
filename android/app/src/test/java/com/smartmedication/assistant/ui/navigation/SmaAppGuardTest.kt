package com.smartmedication.assistant.ui.navigation

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 应用外壳的**结构护栏**。
 *
 * 钉的是「从通知进来时返回栈该怎么走」与「通知权限什么时候问」——
 * 这两件事仪器测试很难覆盖（要真的发通知、真的点通知栏），
 * 钉在**源码**上才拦得住。
 */
class SmaAppGuardTest {

    private val source: String by lazy {
        File(
            findModuleDir(),
            "src/main/java/com/smartmedication/assistant/ui/navigation/SmaApp.kt",
        ).readText()
    }

    private fun findModuleDir(): File {
        var dir = File(System.getProperty("user.dir") ?: error("没有 user.dir")).absoluteFile
        while (true) {
            if (File(dir, "src/main/AndroidManifest.xml").exists()) return dir
            dir = dir.parentFile ?: error("找不到模块目录（含 src/main/AndroidManifest.xml）")
        }
    }

    /**
     * 从通知点进来时，返回键要落回**首页**。
     *
     * 老人是在通知栏里看到「该吃药了」才点进来的——那时候他脑子里是
     * 「回到 App 看看」，不是「回到我刚才在看的设置页」。
     * 不重置栈的话，返回键会把他送回设置页（或者别的页），
     * 那就多绕了一圈。
     */
    @Test
    fun `点通知进来要把返回栈重置到首页`() {
        val idx = source.indexOf("navController.navigate(\"reminder/")
        assertTrue("SmaApp 要有从通知跳提醒页的导航", idx >= 0)

        val block = source.substring(idx, minOf(idx + 1200, source.length))
        assertTrue(
            "从通知进来要 popUpTo(ROUTE_HOME)：返回键要落回首页，而不是老人刚才在看的页",
            block.contains("popUpTo(ROUTE_HOME)"),
        )
    }

    /**
     * 通知权限**不许一进 App 就弹**。
     *
     * 首次进入就弹系统权限框 = 抢在老人看到首页之前拦一道墙，
     * 他还没看到这个 App 是干什么的，就要先做决定。
     * 改成上下文触发（首页给一个「开启提醒」的入口）。
     */
    @Test
    fun `不许一进应用就弹通知权限`() {
        val idx = source.indexOf("notificationPermissionLauncher.launch")
        assertTrue(
            "通知权限应该由上下文触发（首页「开启提醒」入口），不是 LaunchedEffect(Unit) 里自动弹",
            idx < 0,
        )
    }
}
