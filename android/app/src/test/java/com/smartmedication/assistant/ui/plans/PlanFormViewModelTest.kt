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
    fun `识别成功时回填药名与外观`() = runTest {
        val vm = viewModel()
        vm.openIdentify(null)

        vm.identifyAndStore(byteArrayOf(1, 2, 3))

        val phase = vm.identifyPhase.value
        assertTrue(phase is IdentifyPhase.Done)
        assertEquals("阿司匹林肠溶片", vm.identifyDraft.value.name)
        assertEquals("白色圆形片", vm.identifyDraft.value.appearance)
        assertNotNull(vm.identifyDraft.value.photoPath)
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

    // ---------- 旧照片要删掉 ----------

    @Test
    fun `重新拍照后旧照片被删掉`() = runTest {
        val vm = viewModel()
        val oldPath = photoStore.save(byteArrayOf(9, 9, 9))
        vm.onMedicineChange(0) { it.copy(name = "旧药", photoPath = oldPath) }
        vm.openIdentify(0)

        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.confirmIdentify()

        assertNull("换了照片就该把旧的那张删掉", photoStore.read(oldPath))
        assertNotNull(photoStore.read(vm.medicines.value.single().photoPath!!))
    }

    @Test
    fun `删除药物时它的照片被删掉`() = runTest {
        val vm = viewModel()
        vm.openIdentify(null)
        vm.identifyAndStore(byteArrayOf(1, 2, 3))
        vm.onIdentifyNameChange("阿司匹林")
        vm.confirmIdentify()
        val path = vm.medicines.value.last().photoPath!!

        vm.removeMedicine(vm.medicines.value.lastIndex)

        assertNull("删药物就该删它的照片", photoStore.read(path))
    }

    // ---------- 假实现 ----------

    private class FakePlanFormRepository : PlanFormRepository {
        var created: Triple<String, String, List<LocalMedicine>>? = null
        var createdRepeat: RepeatRule? = null
        var planToLoad: LocalPlan? = null

        override suspend fun plan(localId: Long): LocalPlan? = planToLoad

        override suspend fun createPlan(
            title: String,
            time: String,
            medicines: List<LocalMedicine>,
            repeat: RepeatRule,
        ): Long {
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
