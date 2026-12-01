package com.smartmedication.assistant.data.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 同步引擎的**结构护栏**。
 *
 * ## 为什么要有这个文件
 *
 * 「正在跑的那一轮同步不能被新的请求打断」这条语义，在 MockWebServer 替身下
 * **测不出来**：被打断的那轮与补跑的那轮拿到的响应一模一样，从外面看没有差别。
 * 行为测试只能证明「这一轮跑完了」，证明不了「它没被打断过」。
 *
 * 所以这条用**读源码**钉住——就像 [HomeScreenGuardTest] 钉住
 * 「首页不挂标题栏」一样：读源码只能证明「代码长这样」，
 * 但对于「这里必须有一个分支」这种结构约束，它比行为测试更直接。
 *
 * ## 它钉住的是什么
 *
 * `requestSync` 原来无条件 `cancel()` 掉 `pendingJob`——而 `pendingJob`
 * **可能正是正在跑的那一轮**（上一条 requestSync 启动的协程还没跑完时，
 * 又来一条 requestSync，就把上一条 cancel 掉了）。
 *
 * 取消会让同步半途而废：已提交的部分不回滚，没跑完的请求白跑，
 * 待同步项留在半截状态（「N 项待同步」一直挂着）。
 *
 * 正确语义：**去抖计时**可以取消，**正在跑的那一轮**不能——
 * 正在跑时来的请求记下来，等这轮跑完**再补跑一轮**（trailing 语义）。
 */
class SyncEngineGuardTest {

    private val source: String by lazy {
        File(
            findModuleDir(),
            "src/main/java/com/smartmedication/assistant/data/sync/SyncEngine.kt",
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
    fun `requestSync_要先看有没有同步在跑`() {
        val body = requestSyncBody()
        assertTrue(
            "requestSync 必须先判断「有没有同步正在跑」——" +
                "正在跑的时候来的请求要记下来等它跑完再补跑，" +
                "不能直接取消（取消会让这一轮半途而废）",
            body.contains("runningSync"),
        )
    }

    @Test
    fun `requestSync_不无条件取消job`() {
        val body = requestSyncBody()
        // 允许 `debounceJob?.cancel()`（取消去抖计时是对的），
        // 但**不允许**有「取消正在跑的那一轮」的分支——
        // 那种分支长得像 `pendingJob?.cancel()` / `runningJob?.cancel()`，
        // 而变量名里带 running / pending 就是在动正在跑的那一轮。
        val cancelsRunning = Regex("""\b\w*[Rr]unning\w*Job\?\.cancel\(\)""")
            .findAll(body)
            .count()
        assertFalse(
            "requestSync 不许取消「正在跑的那一轮」——" +
                "取消了会让这一轮半途而废（已提交的部分不回滚、没跑的请求白跑）",
            cancelsRunning > 0,
        )
    }

    @Test
    fun `运行中的标志由syncOnce自己置位`() {
        // ⚠️ 标志必须在 `syncOnce` **内部**置位/复位：
        // `syncOnce()` 可以被直接调用（设置页「立即同步」、仪器测试），
        // 那条路上 `requestSync` 根本不知道有同步在跑。
        assertTrue(
            "runningSync 必须在 syncOnce 里面置位——" +
                "否则直接调用 syncOnce 的那条路（设置页「立即同步」）" +
                "会让 requestSync 以为没人在跑，从而打断它",
            source.contains("runningSync = true"),
        )
        assertTrue(
            "runningSync 必须在 syncOnce 的 finally 里复位——" +
                "漏清的话，之后每一次 requestSync 都会以为「还有同步在跑」而永远推迟",
            source.contains("runningSync = false"),
        )
    }

    /** requestSync 那个方法的源码文本。 */
    private fun requestSyncBody(): String {
        val start = source.indexOf("fun requestSync(")
        assertTrue("找不到 requestSync", start >= 0)
        // 到下一个方法定义为止。
        val end = source.indexOf("\n    /**", start).takeIf { it > start }
            ?: source.indexOf("\n    private", start).takeIf { it > start }
            ?: source.length
        return source.substring(start, end)
    }
}
