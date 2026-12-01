package com.smartmedication.assistant.ui.verify

import android.net.Uri
import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.data.repo.VerifyRepository
import com.smartmedication.assistant.data.repo.confirmDose
import com.smartmedication.assistant.domain.model.DetectedMedicine
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.MedicineDifference
import com.smartmedication.assistant.domain.model.VerifyResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 核对页的「完成服用」。
 *
 * 最要紧的一条：**核对没通过就不许写记录**——
 * 否则就是给后端记下一个「核对过」的假账。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VerifyImageViewModelTest {

    private lateinit var photoDir: File
    private lateinit var photoStore: MedicinePhotoStore
    private lateinit var completer: FakeMedicationCompleter
    private lateinit var api: ApiClient

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        photoDir = Files.createTempDirectory("sma-verify").toFile()
        photoStore = MedicinePhotoStore(photoDir)
        completer = FakeMedicationCompleter()
        // 端口 1 是**不可达**的：断网场景用它是现成的。
        api = ApiClient(baseUrl = "http://127.0.0.1:1")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        api.close()
    }

    private val plan = LocalPlan(
        localId = 1L,
        title = "晚间服药",
        time = "20:00",
        medicines = listOf(LocalMedicine(name = "阿司匹林肠溶片", count = 1)),
    )

    private fun viewModel(
        phase: VerifyPhase? = null,
        loadPlanLocalId: Long = plan.localId,
        load: Boolean = true,
        photoCompressor: suspend (ByteArray) -> CompressedImage = { bytes ->
            CompressedImage(bytes, "image/jpeg", 1, 1)
        },
    ): VerifyImageViewModel {
        val vm = VerifyImageViewModel(
            planProvider = { localId -> if (localId == plan.localId) plan else null },
            verifyRepository = VerifyRepository(
                api = api,
                photoStore = photoStore,
                planProvider = { localId -> if (localId == plan.localId) plan else null },
            ),
            photoReader = FakePhotoBytesReader(),
            completer = completer,
            photoStore = photoStore,
            // JVM 单测里 android.graphics 是桩，压图只会得到 "not mocked"——
            // 那样测的就不是「断网」，而是「桩」。这里原样透传，
            // 上传那一步是真的打到不可达端口上。
            photoCompressor = photoCompressor,
        )
        if (load) vm.load(loadPlanLocalId)
        // 直接把阶段摆到位：网络调用不是那一组用例要验的东西。
        if (phase != null) vm.setPhaseForTest(phase)
        return vm
    }

    /**
     * 等这次核对走到**终态**（不再是 Working）。
     *
     * ⚠️ ViewModel 的协程跑在它自己的 scope 里，测试体不会自动等它；
     * 上传那一步还落在真实的 [Dispatchers.IO] 上（不在测试调度器里），
     * 所以 `advanceUntilIdle()` 等不到它——得**挂起**着等状态变化。
     * （不用 Thread.sleep，也不用 withTimeout：runTest 里时间是虚拟的，
     * withTimeout 会立刻超时。）
     */
    private suspend fun VerifyImageViewModel.awaitTerminalPhase(): VerifyPhase =
        phase.first { it !is VerifyPhase.Working }

    @Test
    fun `核对没通过时确认已服用被拒绝`() = runTest {
        val vm = viewModel(phase = VerifyPhase.Done(mismatchedResult()))

        vm.confirmTaken()

        assertEquals("核对没过就不该写记录", 0, completer.confirmCalls)
        assertFalse("也不该发「完成」信号", vm.completed.value)
    }

    @Test
    fun `说不准时确认已服用被拒绝`() = runTest {
        val vm = viewModel(phase = VerifyPhase.Done(unsureResult()))

        vm.confirmTaken()

        assertEquals(0, completer.confirmCalls)
        assertFalse(vm.completed.value)
    }

    @Test
    fun `还没核对时确认已服用被拒绝`() = runTest {
        val vm = viewModel(phase = VerifyPhase.Idle)

        vm.confirmTaken()

        assertEquals(0, completer.confirmCalls)
    }

    @Test
    fun `核对通过时确认已服用会写记录并收尾`() = runTest {
        val vm = viewModel(phase = VerifyPhase.Done(matchedResult()))

        vm.confirmTaken()

        assertEquals(1, completer.confirmCalls)
        assertTrue("核对过就该记成已核对", completer.lastVerified)
        // 四件事必须一起做：写记录、撤通知、撤稍后提醒、标记今天已处理。
        // 漏了标记已处理 → 今天的这一顿没被标记处理 → 闹钟明天再响。
        assertEquals(1, completer.dismissCalls)
        assertEquals(1, completer.cancelSnoozeCalls)
        assertEquals(1, completer.markHandledCalls)
        assertTrue("写完了要发「完成」信号，界面才退回提醒页", vm.completed.value)
    }

    @Test
    fun `例外入口会写记录但标成未核对`() = runTest {
        val vm = viewModel(phase = VerifyPhase.Idle)

        vm.confirmWithoutVerify()

        assertEquals(1, completer.confirmCalls)
        assertFalse("例外入口就是未核对", completer.lastVerified)
        assertEquals(1, completer.cancelSnoozeCalls)
        assertEquals(1, completer.markHandledCalls)
        assertTrue(vm.completed.value)
    }

    /**
     * 计划还没加载到时点「无法核对，直接标记已服用」——
     * **不能静默**。
     *
     * 静默返回的话，老人点了那颗按钮，界面毫无反应：
     * 「点了没反应」比「明确失败」难懂得多（他不知道刚才那一下到底算不算）。
     */
    @Test
    fun `计划还没加载到时例外入口不能静默`() = runTest {
        // load = false：模拟「计划还在读，界面已经能点了」。
        val vm = viewModel(load = false)

        vm.confirmWithoutVerify()

        assertEquals("没计划就不能写记录", 0, completer.confirmCalls)
        assertFalse("也不该发「完成」信号", vm.completed.value)
        val phase = vm.phase.value
        assertTrue("要点一下就得看到失败，实际是 $phase", phase is VerifyPhase.Failed)
        assertEquals(
            "还没加载好，请稍后再试",
            (phase as VerifyPhase.Failed).message,
        )
    }

    @Test
    fun `计划还没加载到时确认已服用也不能静默`() = runTest {
        val vm = viewModel(load = false)

        vm.confirmTaken()

        assertEquals(0, completer.confirmCalls)
        assertFalse(vm.completed.value)
        assertTrue(
            "要点一下就得看到失败，实际是 ${vm.phase.value}",
            vm.phase.value is VerifyPhase.Failed,
        )
    }

    // ---------- 断网场景 ----------

    /**
     * 断网时核对失败，但**例外的路走得通**。
     *
     * 老人问的那句话：「没网络连接时可以直接跳过验证步骤」——成立与否要**跑出来**才算数。
     * 这里真的走一遍「拍照 → 上传失败」，不是把阶段摆到位。
     */
    @Test
    fun `断网时核对失败但仍可以直接标记已服用`() = runTest {
        val vm = viewModel()   // ApiClient 指向 127.0.0.1:1（不可达）

        vm.onPhotoBytesForTest(byteArrayOf(1, 2, 3))
        // 等上传真的失败（上传落在真实的 IO 调度器上，测试体得自己等）。
        val phase = vm.awaitTerminalPhase()

        assertTrue("断网时应该是失败状态，实际是 $phase", phase is VerifyPhase.Failed)
        val failed = phase as? VerifyPhase.Failed
        val message = failed?.message.orEmpty()
        assertTrue(
            "失败文案要说明是网络问题，实际是 $message",
            message.contains("网络连接失败"),
        )

        // 例外入口：直接标记已服用
        vm.confirmWithoutVerify()

        assertEquals("该写一条记录", 1, completer.confirmCalls)
        assertFalse("没核对过就是没核对过", completer.lastVerified)
        assertEquals("要撤掉稍后提醒", 1, completer.cancelSnoozeCalls)
        assertEquals("要标记今天这一顿已处理（漏了 → 闹钟明天再响）", 1, completer.markHandledCalls)
        assertTrue("写完了要退回提醒页", vm.completed.value)
    }

    @Test
    fun `断网时照片不丢`() = runTest {
        val vm = viewModel()

        vm.onPhotoBytesForTest(byteArrayOf(1, 2, 3))
        vm.awaitTerminalPhase()

        assertNotNull("失败也要留着照片——网络抖一下不该让老人重新摆药重拍", vm.preview.value)
    }

    @Test
    fun `重试用的是同一张照片`() = runTest {
        val vm = viewModel()

        vm.onPhotoBytesForTest(byteArrayOf(7, 8, 9))
        vm.awaitTerminalPhase()
        val first = vm.preview.value
        vm.retry()
        vm.awaitTerminalPhase()
        val second = vm.preview.value

        assertArrayEquals("重试不该换照片", first, second)
    }

    @Test
    fun `重试不重新压缩照片`() = runTest {
        // ⚠️ 压缩一张 12MP 照片要 0.3–1 秒 CPU + 约 17MB 内存峰值。
        // 网络抖一下老人点「重试」，重新压一遍就是白等那 0.3–1 秒——
        // 而照片**根本没变**，压出来的字节必然一模一样。
        //
        // 建计划那条链路早就缓存了压缩结果（`PlanFormViewModel`），
        // 核对这条链路漏了。补上。
        var compressCalls = 0
        val vm = viewModel(
            photoCompressor = { bytes ->
                compressCalls += 1
                CompressedImage(bytes, "image/jpeg", 1, 1)
            },
        )

        vm.onPhotoBytesForTest(byteArrayOf(7, 8, 9))
        vm.awaitTerminalPhase()
        assertEquals("第一次要压一次", 1, compressCalls)

        vm.retry()
        vm.awaitTerminalPhase()

        assertEquals(
            "重试不该重新压缩——照片没变，压出来必然一模一样，" +
                "白等那 0.3–1 秒 CPU 和 17MB 内存峰值",
            1,
            compressCalls,
        )
    }

    /**
     * 失败文案是**固定的中文**，不是异常原文。
     *
     * ⚠️ 后端给的**业务失败**原文要保留（那是给老人看的中文），
     * 但兜底那条 `catch (e: Exception)` 不许把异常消息透出去——
     * 消息里可能带着本地库 JSON 的一角（**健康数据**）。
     */
    @Test
    fun `兜底失败时给固定的中文文案而不是异常原文`() = runTest {
        val vm = viewModel(
            photoCompressor = { bytes ->
                throw IllegalStateException("坏 JSON：{\"title\":\"降压药\"}")
            },
        )

        vm.onPhotoBytesForTest(byteArrayOf(7, 8, 9))
        val phase = vm.awaitTerminalPhase()

        assertTrue("应该是失败态，实际是 $phase", phase is VerifyPhase.Failed)
        val message = (phase as VerifyPhase.Failed).message
        assertEquals("识别失败，请稍后重试", message)
        assertFalse(
            "异常原文可能带本地库内容（健康数据），不能透给老人",
            message.contains("降压药"),
        )
    }

    /**
     * 对照组：断网时**不能**走「确认已服用」那条路。
     *
     * 两条路径不能串：例外入口写 `verified=false`，核对通过才写 `verified=true`。
     */
    @Test
    fun `断网时确认已服用被拒绝`() = runTest {
        val vm = viewModel()
        vm.onPhotoBytesForTest(byteArrayOf(1, 2, 3))
        vm.awaitTerminalPhase()

        vm.confirmTaken()

        assertEquals("核对没通过就不许写记录", 0, completer.confirmCalls)
        assertFalse(vm.completed.value)
    }

    // ---------- 结果构造 ----------

    private fun matchedResult() = VerifyResult(
        matched = true,
        detected = listOf(
            DetectedMedicine(
                name = "阿司匹林肠溶片",
                count = 1,
                confidence = 0.96,
                source = "reference",
                appearance = null,
                matchedName = "阿司匹林肠溶片",
            ),
        ),
        differences = emptyList(),
        resultMessage = "检测结果与当前服药计划一致",
        needsManualConfirmation = false,
    )

    private fun mismatchedResult() = VerifyResult(
        matched = false,
        detected = listOf(
            DetectedMedicine(
                name = "阿司匹林肠溶片",
                count = 2,
                confidence = 0.9,
                source = "reference",
                appearance = null,
                matchedName = null,
            ),
        ),
        differences = listOf(
            MedicineDifference(
                name = "阿司匹林肠溶片",
                expected = 1,
                detected = 2,
                reason = "count_mismatch",
            ),
        ),
        resultMessage = "「阿司匹林肠溶片」数量与计划不一致，请重新核对。",
        needsManualConfirmation = false,
    )

    private fun unsureResult() = VerifyResult(
        matched = false,
        detected = listOf(
            DetectedMedicine(
                name = "阿司匹林肠溶片",
                count = 1,
                confidence = 0.4,
                source = "reference",
                appearance = null,
                matchedName = null,
            ),
        ),
        differences = emptyList(),
        resultMessage = "存在无法可靠识别的药片，请人工确认。",
        needsManualConfirmation = true,
    )

    // ---------- 假实现 ----------

    /**
     * 假实现**照着生产的 `AppMedicationCompleter` 摆**：那边也是调 [confirmDose]，
     * 这里照抄一遍，于是「核对通过 → 四步收尾都做了」这条断言仍然有效。
     * 顺序本身由 `DoseConfirmationTest` 钉住。
     */
    private class FakeMedicationCompleter : MedicationCompleter {
        var confirmCalls = 0
        var lastVerified: Boolean = false
        var dismissCalls = 0
        var cancelSnoozeCalls = 0
        var markHandledCalls = 0

        override suspend fun confirmTaken(plan: LocalPlan, verified: Boolean) {
            confirmCalls++
            lastVerified = verified
            confirmDose(
                writeRecord = {},
                dismissNotification = { dismissCalls++ },
                cancelSnoozeAlarm = { cancelSnoozeCalls++ },
                markHandledToday = { markHandledCalls++ },
            )
        }
    }

    private class FakePhotoBytesReader : PhotoBytesReader {
        override suspend fun read(uri: Uri): ByteArray = byteArrayOf(1, 2, 3)
    }
}
