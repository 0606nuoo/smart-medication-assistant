package com.smartmedication.assistant.ui.plans

import android.net.Uri
import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.repo.IdentifyRepository
import com.smartmedication.assistant.data.repo.PlanFormRepository
import com.smartmedication.assistant.domain.model.IdentifyResult
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/**
 * 计划表单的规则。
 *
 * 钉住最要紧的两条：
 * - **照片必填**（照片是核对的基准，没图就无从核对）；
 * - **「AI 识别成功」不是必填**——AI 挂了 / 拍糊了，用户手打药名照样能建计划。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanFormViewModelTest {

    private lateinit var photoDir: File
    private lateinit var photoStore: MedicinePhotoStore
    private lateinit var repository: FakePlanFormRepository

    @Before
    fun setUp() {
        // ViewModel 的 viewModelScope 走 Dispatchers.Main，单测里要把它换掉。
        Dispatchers.setMain(UnconfinedTestDispatcher())
        photoDir = Files.createTempDirectory("sma-plan-form").toFile()
        // 照片仓库用 **Unconfined**：存/读/删就在调用处同步完成。
        //
        // ⚠️ 用真的 Dispatchers.IO 的话，「删药物时照片被删掉」那条断言是**竞态**：
        // `removeMedicine` 是在 `viewModelScope.launch` 里删的（不阻塞界面），
        // 而断言紧跟着就去读文件——删和读在两个 IO 线程上赛跑。
        // 本机通常删赢（12 次全过），CI 机器上读赢过一次（红过一次）。
        // 断言不能靠运气：把调度器换成 Unconfined，删除就在调用处完成。
        photoStore = MedicinePhotoStore(photoDir, Dispatchers.Unconfined)
        repository = FakePlanFormRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        identifyRepository: IdentifyRepository = FakeIdentifyRepository(),
    ) = PlanFormViewModel(
        repository = repository,
        identifyRepository = identifyRepository,
        photoReader = FakePhotoBytesReader(byteArrayOf(1, 2, 3)),
        photoStore = photoStore,
        // 压缩用假的：android.graphics 在 JVM 单测里不可用。
        compress = { bytes ->
            CompressedImage(bytes = bytes, mimeType = "image/jpeg", width = 100, height = 100)
        },
    )

    // ---------- 保存校验 ----------

    @Test
    fun `有药名但没有照片时保存报错`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("早间服药")
        vm.onTimeChange("08:00")
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林") }

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("请给每种药物拍一张照片", (state as FormState.Invalid).message)
        assertNull("校验没过就不该保存", repository.created)
    }

    @Test
    fun `有照片但没有药名时保存报错`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("早间服药")
        vm.onMedicineChange(0) { it.copy(photoPath = "medicine_photos/x.jpg") }

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("请填写药物名称", (state as FormState.Invalid).message)
        assertNull(repository.created)
    }

    @Test
    fun `有照片加手打药名能保存成功`() = runTest {
        // 这是**AI 识别失败**时的路径：照片有、药名用户自己打——照样能建计划。
        // 若把「AI 识别成功」也设成硬前置，AI 一挂就完全没法建计划。
        val vm = viewModel()
        vm.onTitleChange("早间服药")
        vm.onTimeChange("08:00")
        vm.onMedicineChange(0) {
            it.copy(name = "阿司匹林肠溶片", photoPath = "medicine_photos/x.jpg")
        }

        vm.save()

        assertTrue("应该保存成功：${vm.formState.value}", vm.formState.value is FormState.Saved)
        val medicines = repository.created?.third.orEmpty()
        assertEquals(1, medicines.size)
        assertEquals("阿司匹林肠溶片", medicines.single().name)
        assertEquals("medicine_photos/x.jpg", medicines.single().photoPath)
    }

    @Test
    fun `完全空的行被静默忽略`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("早间服药")
        vm.onMedicineChange(0) {
            it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg")
        }
        // 多出来的一行什么都没填 → 忽略，不报错。
        vm.onMedicineChange(1) { it }

        vm.save()

        assertTrue(vm.formState.value is FormState.Saved)
        assertEquals(1, repository.created?.third?.size)
    }

    @Test
    fun `标题为空时保存报错`() = runTest {
        val vm = viewModel()
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg") }

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("请填写计划名称", (state as FormState.Invalid).message)
    }

    @Test
    fun `每周没选星期时保存报错`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("工作日服药")
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg") }
        vm.onRepeatChange(
            RepeatRule(type = RepeatType.WEEKLY, daysOfWeek = emptySet()),
        )

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("请选择每周的哪几天", (state as FormState.Invalid).message)
        assertNull(repository.created)
    }

    @Test
    fun `每隔少于 2 天时保存报错`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("隔天服药")
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg") }
        vm.onRepeatChange(
            RepeatRule(type = RepeatType.INTERVAL, intervalDays = 1),
        )

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("每隔几天请填 2 到 365", (state as FormState.Invalid).message)
        assertNull(repository.created)
    }

    @Test
    fun `每 N 天没有开始日期时保存报错`() = runTest {
        // 没有锚点算不出相位：本地会退化成「每天」天天响，后端也会拒（422）。
        val vm = viewModel()
        vm.onTitleChange("隔天服药")
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg") }
        vm.onRepeatChange(
            RepeatRule(type = RepeatType.INTERVAL, intervalDays = 2, startDate = null),
        )

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("每 N 天需要开始日期", (state as FormState.Invalid).message)
        assertNull(repository.created)
    }

    @Test
    fun `结束日期早于开始日期时保存报错`() = runTest {
        // 这种规则后端会拒（422），本地却已经存下来了 → 既同步不上去也不响。
        val vm = viewModel()
        vm.onTitleChange("工作日服药")
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg") }
        vm.onRepeatChange(
            RepeatRule(
                type = RepeatType.WEEKLY,
                daysOfWeek = setOf(1),
                startDate = "2026-12-01",
                endDate = "2026-11-20",
            ),
        )

        vm.save()

        val state = vm.formState.value
        assertTrue(state is FormState.Invalid)
        assertEquals("结束日期不能早于开始日期", (state as FormState.Invalid).message)
        assertNull(repository.created)
    }

    @Test
    fun `改了重复规则后保存带上新规则`() = runTest {
        val vm = viewModel()
        vm.onTitleChange("工作日服药")
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林", photoPath = "medicine_photos/x.jpg") }
        vm.onRepeatChange(
            RepeatRule(
                type = RepeatType.WEEKLY,
                daysOfWeek = setOf(1, 3, 5),
                startDate = "2026-11-30",
            ),
        )

        vm.save()

        assertTrue(vm.formState.value is FormState.Saved)
        val repeat = repository.createdRepeat
        assertEquals(RepeatType.WEEKLY, repeat?.type)
        assertEquals(setOf(1, 3, 5), repeat?.daysOfWeek)
        assertEquals("2026-11-30", repeat?.startDate)
    }

    @Test
    fun `编辑模式回填重复规则`() = runTest {
        repository.planToLoad = LocalPlan(
            localId = 1L,
            title = "工作日服药",
            time = "08:00",
            medicines = listOf(LocalMedicine("阿司匹林", 1)),
            repeat = RepeatRule(
                type = RepeatType.WEEKLY,
                daysOfWeek = setOf(1, 3, 5),
                startDate = "2026-11-30",
                endDate = "2026-12-05",
            ),
        )
        val vm = viewModel()

        vm.start(existingPlanLocalId = 1L)

        assertEquals(RepeatType.WEEKLY, vm.repeat.value.type)
        assertEquals(setOf(1, 3, 5), vm.repeat.value.daysOfWeek)
        assertEquals("2026-11-30", vm.repeat.value.startDate)
        assertEquals("2026-12-05", vm.repeat.value.endDate)
    }

    @Test
    fun `新建时开始日期默认今天`() = runTest {
        val vm = viewModel()

        assertEquals(LocalDate.now().toString(), vm.repeat.value.startDate)
    }

    // ---------- 识别失败时照片不能丢 ----------

    @Test
    fun `识别失败时照片没丢 用户还能手动填写`() = runTest {
        val failing = FakeIdentifyRepository(error = ApiException("AI 识别服务未配置"))
        val vm = viewModel(identifyRepository = failing)
        vm.openIdentify(null)

        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        val phase = vm.identifyPhase.value
        assertTrue(phase is IdentifyPhase.Failed)
        assertEquals("AI 识别服务未配置", (phase as IdentifyPhase.Failed).message)

        // **照片存下来了**——用户不用重拍。
        val path = vm.identifyDraft.value.photoPath
        assertNotNull("识别失败也要把照片存好", path)
        assertTrue(photoStore.read(path!!)!!.isNotEmpty())

        // 可以自己打药名，照样把这一味药加进计划。
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.confirmIdentify()

        val added = vm.medicines.value.last()
        assertEquals("阿司匹林肠溶片", added.name)
        assertEquals(path, added.photoPath)
    }

    @Test
    fun `识别成功时读到的药名单独存放 不覆盖用户手输的药名`() = runTest {
        val vm = viewModel()
        vm.openIdentify(null)
        // 用户先手输了药名。
        vm.onIdentifyNameChange("阿司匹林肠溶片")

        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        val phase = vm.identifyPhase.value
        assertTrue(phase is IdentifyPhase.Done)
        // ⚠️ **药名不再由 AI 回填** —— 药名是用户手输的。
        assertEquals("阿司匹林肠溶片", vm.identifyDraft.value.name)
        // AI 读到的名字另存，用来比对。
        assertEquals("阿司匹林肠溶片", vm.identifyDraft.value.readName)
        assertEquals("白色圆形片", vm.identifyDraft.value.appearance)
        assertNotNull(vm.identifyDraft.value.photoPath)
    }

    @Test
    fun `识别读到的药名与手输的不一致时 不让加入计划`() = runTest {
        val vm = viewModel(
            identifyRepository = FakeIdentifyRepository(
                result = IdentifyResult(
                    name = "布洛芬缓释胶囊",
                    appearance = "白色胶囊",
                    count = 1,
                    confidence = 0.9,
                )
            )
        )
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        vm.confirmIdentify()

        val state = vm.formState.value
        assertTrue("药名对不上就不该通过", state is FormState.Invalid)
        assertTrue(
            "提示要说清两个名字分别是什么",
            (state as FormState.Invalid).message.contains("布洛芬缓释胶囊") &&
                state.message.contains("阿司匹林肠溶片"),
        )
        assertTrue("弹层不能关", vm.identifySheetOpen.value)
        assertTrue("没通过就不该加进计划", vm.medicines.value.none { it.name.isNotBlank() })
    }

    @Test
    fun `识别没读出药名时 不让加入计划`() = runTest {
        val vm = viewModel(
            identifyRepository = FakeIdentifyRepository(
                result = IdentifyResult(
                    name = "",
                    appearance = "",
                    count = 1,
                    confidence = 0.2,
                )
            )
        )
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        vm.confirmIdentify()

        val state = vm.formState.value
        assertTrue("没认出药名就不该通过", state is FormState.Invalid)
        assertEquals(
            "没认出药名，请拍一张能看清药名的照片",
            (state as FormState.Invalid).message,
        )
        assertTrue("弹层不能关", vm.identifySheetOpen.value)
    }

    @Test
    fun `药名与读出的一致时可以加入计划`() = runTest {
        val vm = viewModel()
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        vm.confirmIdentify()

        assertFalse("通过了就不该报错", vm.formState.value is FormState.Invalid)
        assertFalse("通过了就该关弹层", vm.identifySheetOpen.value)
        assertEquals("阿司匹林肠溶片", vm.medicines.value.last().name)
    }

    @Test
    fun `没跑过识别时不比对药名 只改数量也能加入`() = runTest {
        // 编辑老计划时可能压根没重新识别（照片是原来的）。
        // 那时不该拿「没有读到的名字」去拦老人。
        val vm = viewModel()
        val oldPath = photoStore.save(byteArrayOf(9, 9, 9))
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林肠溶片", photoPath = oldPath) }
        vm.openIdentify(0)
        // 没有跑识别 → readName 仍是 null
        vm.confirmIdentify()

        assertFalse("没跑识别就不该拦", vm.formState.value is FormState.Invalid)
        assertEquals("阿司匹林肠溶片", vm.medicines.value.single().name)
    }

    @Test
    fun `保存时改了药名与照片读出的对不上 被拦住`() = runTest {
        val vm = viewModel()
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()

        // 在主表单里把药名改了，但没回去重拍照片。
        vm.onMedicineChange(0) { it.copy(name = "布洛芬缓释胶囊") }
        vm.onTitleChange("早间服药")
        vm.onTimeChange("08:00")
        vm.save()

        val state = vm.formState.value
        assertTrue("改了药名就该被拦住", state is FormState.Invalid)
        assertNull("没通过就不该保存", repository.created)
    }

    @Test
    fun `识别失败后重试用同一张照片`() = runTest {
        val failing = FakeIdentifyRepository(error = ApiException("网络连接失败，请检查网络后重试"))
        val vm = viewModel(identifyRepository = failing)
        vm.openIdentify(null)
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        assertTrue(vm.identifyPhase.value is IdentifyPhase.Failed)

        // 重试：不该让用户重拍。
        vm.retryIdentify()

        assertEquals("重试后还是失败", true, vm.identifyPhase.value is IdentifyPhase.Failed)
        assertEquals(2, failing.calls)
    }

    @Test
    fun `换了照片后旧照片读到的药名不再作数`() = runTest {
        // ⚠️ 换了一张照片，**上一张读到的药名就作废了**：
        // 拿旧照片的药名去跟新照片比，比的都不是同一张图。
        val vm = viewModel()
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        assertEquals("阿司匹林肠溶片", vm.identifyDraft.value.readName)

        // 再拍一张，但这张识别失败了。
        val failing = FakeIdentifyRepository(error = ApiException("网络连接失败"))
        val vm2 = viewModel(identifyRepository = failing)
        vm2.openIdentify(null)
        vm2.onIdentifyNameChange("阿司匹林肠溶片")
        vm2.identifyAndStore(byteArrayOf(4, 5, 6))

        assertNull(
            "新照片还没读出药名，旧照片的读数必须作废",
            vm2.identifyDraft.value.readName,
        )
    }

    @Test
    fun `识别失败后不比对药名 照片还在可以手写加入`() = runTest {
        // AI 挂了 → 照片还在，用户手打药名照样能加（既有规矩：
        // 必填的是照片，不是「AI 识别成功」）。
        val failing = FakeIdentifyRepository(error = ApiException("AI 识别服务未配置"))
        val vm = viewModel(identifyRepository = failing)
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        assertTrue(vm.identifyPhase.value is IdentifyPhase.Failed)

        vm.confirmIdentify()

        assertFalse("识别失败不该拦（没读出 ≠ 读出且不符）", vm.formState.value is FormState.Invalid)
        assertEquals("阿司匹林肠溶片", vm.medicines.value.last().name)
    }

    // ---------- 旧照片要删掉 ----------

    @Test
    fun `重新拍照后旧照片在整条计划保存成功后才删掉`() = runTest {
        val vm = viewModel()
        val oldPath = photoStore.save(byteArrayOf(9, 9, 9))
        // 药名要与 AI 读到的「阿司匹林肠溶片」一致，否则提交会被拦。
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林肠溶片", photoPath = oldPath) }
        vm.openIdentify(0)

        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()

        // ⚠️ **此刻还没删**：整条计划还没保存。
        // 删早了，后面若校验失败/保存异常/用户退出，
        // 已落库的旧计划就指着那张被删掉的旧图 —— 照片没了，核对就废了。
        assertNotNull("计划还没保存，旧照片不能删", photoStore.read(oldPath))

        vm.onTitleChange("早间服药")
        vm.onTimeChange("08:00")
        vm.save()

        assertNull("保存成功了才删旧照片", photoStore.read(oldPath))
        assertNotNull(photoStore.read(vm.medicines.value.single().photoPath!!))
    }

    @Test
    fun `照片存不下来时不继续识别`() = runTest {
        // ⚠️ **存不下就别往下走**。
        // 编辑已有药物时草稿里还指着**旧照片**；要是接着识别，
        // 新照片读出的药名会写进这个旧照片的草稿里 ——
        // 最后存成「旧照片 + 新照片读出的名字」，药名与照片对不上。
        val readOnlyDir = Files.createTempDirectory("sma-readonly").toFile()
        readOnlyDir.setWritable(false)
        val brokenStore = MedicinePhotoStore(readOnlyDir, Dispatchers.Unconfined)

        val vm = PlanFormViewModel(
            repository = repository,
            identifyRepository = FakeIdentifyRepository(),
            photoReader = FakePhotoBytesReader(byteArrayOf(1, 2, 3)),
            photoStore = brokenStore,
            compress = { bytes ->
                CompressedImage(bytes = bytes, mimeType = "image/jpeg", width = 100, height = 100)
            },
        )
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")

        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        assertTrue(
            "照片存不下来就该失败，不能继续识别",
            vm.identifyPhase.value is IdentifyPhase.Failed,
        )
        assertNull(
            "没存下照片就没有「照片上读到的药名」",
            vm.identifyDraft.value.readName,
        )
        readOnlyDir.setWritable(true)
    }

    @Test
    fun `保存失败时旧照片不能删`() = runTest {
        val vm = viewModel()
        val oldPath = photoStore.save(byteArrayOf(9, 9, 9))
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林肠溶片", photoPath = oldPath) }
        vm.openIdentify(0)
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()

        // 让保存失败。
        repository.failCreate = true
        vm.onTitleChange("早间服药")
        vm.onTimeChange("08:00")
        vm.save()

        assertTrue(vm.formState.value is FormState.Failed)
        assertNotNull(
            "保存失败了旧照片必须还在（已落库的旧计划还指着它）",
            photoStore.read(oldPath),
        )
    }

    /**
     * 保存失败的文案是**固定的中文**，不是异常原文。
     *
     * 异常原文可能是本地库 JSON 的一角（**健康数据**）：
     * 写着「降压药」「胰岛素」这类内容，不该出现在给老人看的错误提示里。
     */
    @Test
    fun `保存失败时给固定的中文文案而不是异常原文`() = runTest {
        val vm = viewModel()
        val oldPath = photoStore.save(byteArrayOf(9, 9, 9))
        vm.onMedicineChange(0) { it.copy(name = "阿司匹林肠溶片", photoPath = oldPath) }
        vm.openIdentify(0)
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()
        repository.failCreate = true
        vm.onTitleChange("早间服药")
        vm.onTimeChange("08:00")

        vm.save()

        val failed = vm.formState.value
        assertTrue("保存失败就该是失败态，实际是 $failed", failed is FormState.Failed)
        val message = (failed as FormState.Failed).message
        assertEquals("保存失败，请稍后重试", message)
        assertFalse(
            "异常原文可能带本地库内容（健康数据），不能透给老人",
            message.contains("保存失败了"),
        )
    }

    @Test
    fun `药名对不上时旧照片不会被删掉`() = runTest {
        // ⚠️ 提交被拒 → 这一味药仍然指着**原来那张**照片。
        // 那张照片必须还在 —— 删了就成了一条指向空文件的计划。
        val vm = viewModel()
        val oldPath = photoStore.save(byteArrayOf(9, 9, 9))
        vm.onMedicineChange(0) { it.copy(name = "布洛芬缓释胶囊", photoPath = oldPath) }
        vm.openIdentify(0)

        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()

        assertTrue("药名对不上就该被拦", vm.formState.value is FormState.Invalid)
        assertNotNull("提交被拒不删旧照片", photoStore.read(oldPath))
        assertEquals(
            "药名也不该被改掉",
            "布洛芬缓释胶囊",
            vm.medicines.value.single().name,
        )
    }

    @Test
    fun `删除药物时它的照片被删掉`() = runTest {
        val vm = viewModel()
        vm.openIdentify(null)
        vm.onIdentifyNameChange("阿司匹林肠溶片")
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()
        val path = vm.medicines.value.last().photoPath!!

        vm.removeMedicine(vm.medicines.value.lastIndex)

        assertNull("删药物就该删它的照片", photoStore.read(path))
    }

    // ---------- 校验失败后错误**常驻**（不是 4 秒就没了） ----------

    /**
     * 校验失败后错误要**留在表单上**，直到用户改了东西。
     *
     * ⚠️ 原来只有一条 4 秒的提示条：老人点完「保存计划」，
     * 提示一闪就没了——他还没看清说的是什么，就只剩下一个"没反应"的表单。
     */
    @Test
    fun `校验失败后错误状态不会自己消失`() = runTest {
        val vm = viewModel()

        vm.save()

        val state = vm.formState.value
        assertTrue("校验失败就该是失败态，实际是 $state", state is FormState.Invalid)
        assertEquals("请填写计划名称", (state as FormState.Invalid).message)
    }

    @Test
    fun `改了字段之后错误提示消失`() = runTest {
        val vm = viewModel()
        vm.save()
        assertTrue(vm.formState.value is FormState.Invalid)

        vm.onTitleChange("早间服药")

        assertEquals(
            "用户已经在改了 → 错误提示该退场",
            FormState.Editing,
            vm.formState.value,
        )
    }

    // ---------- 「有未保存改动」：返回前要问一句 ----------

    @Test
    fun `刚打开表单什么都不算有未保存改动`() = runTest {
        val vm = viewModel()

        assertFalse(
            "什么都没改就不该拦着他走",
            vm.hasUnsavedChanges.value,
        )
    }

    @Test
    fun `改了标题就算有未保存改动`() = runTest {
        val vm = viewModel()

        vm.onTitleChange("早间服药")

        assertTrue(
            "填了东西就走 → 那些内容会白填，老人得重填一遍",
            vm.hasUnsavedChanges.value,
        )
    }

    @Test
    fun `编辑已有计划时刚加载出来不算有未保存改动`() = runTest {
        repository.planToLoad = existingPlan()
        val vm = viewModel()
        vm.start(existingPlan().localId)
        // 等加载完成
        while (vm.loading.value) { kotlinx.coroutines.yield() }

        assertFalse(
            "刚打开一条已有计划什么都没改 → 不该拦着他走",
            vm.hasUnsavedChanges.value,
        )
    }

    @Test
    fun `编辑时改回原样就不算有未保存改动`() = runTest {
        repository.planToLoad = existingPlan()
        val vm = viewModel()
        vm.start(existingPlan().localId)
        while (vm.loading.value) { kotlinx.coroutines.yield() }

        vm.onTitleChange("临时改一下")
        assertTrue(vm.hasUnsavedChanges.value)

        vm.onTitleChange(existingPlan().title)
        assertFalse(
            "改回原样了就没什么可丢的，不该再拦着他",
            vm.hasUnsavedChanges.value,
        )
    }

    // ---------- 假实现 ----------

    /** 一条已存在的计划（编辑模式用）。 */
    private fun existingPlan(): LocalPlan = LocalPlan(
        localId = 1L,
        title = "工作日服药",
        time = "08:00",
        medicines = listOf(LocalMedicine("阿司匹林", 1)),
        repeat = RepeatRule(
            type = RepeatType.WEEKLY,
            daysOfWeek = setOf(1, 3, 5),
            startDate = "2026-11-30",
            endDate = "2026-12-05",
        ),
    )

    private class FakePlanFormRepository : PlanFormRepository {
        var created: Triple<String, String, List<LocalMedicine>>? = null
        var createdRepeat: RepeatRule? = null
        var planToLoad: LocalPlan? = null
        /** 置 true 让保存抛异常（测「保存失败时不能删旧照片」）。 */
        var failCreate: Boolean = false

        override suspend fun plan(localId: Long): LocalPlan? = planToLoad

        override suspend fun createPlan(
            title: String,
            time: String,
            medicines: List<LocalMedicine>,
            repeat: RepeatRule,
        ): Long {
            if (failCreate) throw IllegalStateException("保存失败了")
            created = Triple(title, time, medicines)
            createdRepeat = repeat
            return 1L
        }

        override suspend fun updatePlan(
            localId: Long,
            title: String,
            time: String,
            medicines: List<LocalMedicine>,
            repeat: RepeatRule,
        ) {
            created = Triple(title, time, medicines)
            createdRepeat = repeat
        }
    }

    private class FakeIdentifyRepository(
        private val result: IdentifyResult = IdentifyResult(
            name = "阿司匹林肠溶片",
            appearance = "白色圆形片",
            count = 1,
            confidence = 0.96,
        ),
        private val error: ApiException? = null,
    ) : IdentifyRepository {
        var calls: Int = 0

        override suspend fun identify(image: CompressedImage): IdentifyResult {
            calls++
            error?.let { throw it }
            return result
        }
    }

    private class FakePhotoBytesReader(
        private val bytes: ByteArray?,
    ) : PhotoBytesReader {
        override suspend fun read(uri: Uri): ByteArray =
            bytes ?: throw IllegalStateException("照片读取失败")
    }
}
