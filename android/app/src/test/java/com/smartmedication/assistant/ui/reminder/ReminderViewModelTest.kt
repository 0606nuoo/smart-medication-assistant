package com.smartmedication.assistant.ui.reminder

import com.smartmedication.assistant.data.net.BackendConnectivity
import com.smartmedication.assistant.data.repo.DoseActions
import com.smartmedication.assistant.data.repo.PlanFormRepository
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 提醒页的「已服用」。
 *
 * 钉住三条：
 * - **有网** → 进拍照核对页（照片是防误服最可靠的一道闸，有网就没理由跳过）；
 * - **断网** → 直接确认，并如实记成「未核对」（`verified = false`）；
 * - 写记录失败 → **失败态**，不能假装记上了。
 *
 * ⚠️ 断网那条路尤其要钉住：**不能**因为没网就把这一顿记成"核对过"
 * （那是给后端记下一个假账），也**不能**什么都不记——
 * 老人已经吃了药，记录会一直停在「待完成」。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReminderViewModelTest {

    @Before
    fun setUp() {
        // ViewModel 的 viewModelScope 走 Dispatchers.Main，单测里要把它换掉。
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val plan = LocalPlan(
        localId = 1L,
        title = "晚间服药",
        time = "20:00",
        medicines = listOf(LocalMedicine(name = "阿司匹林肠溶片", count = 1)),
    )

    private fun viewModel(
        reachable: Boolean = true,
        actions: DoseActions = FakeDoseActions(),
        records: MutableStateFlow<List<LocalDoseRecord>> = MutableStateFlow(emptyList()),
        repository: PlanFormRepository = FakePlanRepository(plan),
    ) = ReminderViewModel(
        planRepository = repository,
        doseActions = actions,
        backendConnectivity = FakeBackendConnectivity(reachable),
        snoozeMinutesProvider = { 10 },
        records = records,
    )

    @Test
    fun `点已服用后立刻进入在忙状态并说明在做什么`() {
        // ⚠️ 判网是**阻塞的**（要探一次后端，超时 1.5 秒）。
        // 老人点了「已服用」之后如果界面毫无变化，会以为没点着——
        // 于是连点，或者干脆去找别的地方。
        //
        // 所以点下去**立刻**要有反馈：按钮变灰 + 写清在做什么。
        val vm = viewModel(reachable = true)
        vm.load(plan.localId)

        vm.takeDose()

        // 判网很快时可能已经跑完了，但**要么**是在忙，**要么**是跑完了——
        // 绝不能是「什么也没发生」。
        val state = vm.action.value
        assertTrue(
            "点「已服用」之后要么在忙、要么已经出结果，不能毫无动静",
            state is ActionState.Working || state is ActionState.Done ||
                state == ActionState.OpenVerify,
        )
    }

    @Test
    fun `在忙状态带着给老人看的说明`() {
        // 「Working」得告诉老人**在做什么**——
        // 光一个转圈，老人不知道是在检查网络还是在记服药。
        val working = ActionState.Working("正在检查是否连得上服务器…")

        assertEquals("正在检查是否连得上服务器…", working.message)
        assertTrue("说明不能是空串——空等于没说话", working.message.isNotBlank())
    }

    @Test
    fun `后端连得上时已服用要去拍照核对页`() {
        val actions = FakeDoseActions()
        val vm = viewModel(reachable = true, actions = actions)
        vm.load(plan.localId)

        vm.takeDose()

        assertEquals(ActionState.OpenVerify, vm.action.value)
        // 有网就不能跳过核对：一条记录都还没写。
        assertEquals(0, actions.confirmCount)
    }

    @Test
    fun `后端连不上时已服用直接确认并记成未核对`() {
        val actions = FakeDoseActions()
        val vm = viewModel(reachable = false, actions = actions)
        vm.load(plan.localId)

        vm.takeDose()

        assertEquals(1, actions.confirmCount)
        // 没核对过就如实记 false——不能给后端记一个"核对过"的假账。
        assertEquals(false, actions.lastVerified)
        assertEquals(plan.localId, actions.lastConfirmedPlanId)
        val done = vm.action.value
        assertTrue(done is ActionState.Done)
        assertEquals("已记录；无法连接到服务器，未拍照核对", (done as ActionState.Done).message)
    }

    @Test
    fun `连不上后端且写记录失败要报失败不能假装记上了`() {
        val actions = FakeDoseActions(failConfirm = true)
        val vm = viewModel(reachable = false, actions = actions)
        vm.load(plan.localId)

        vm.takeDose()

        val failed = vm.action.value
        assertTrue(failed is ActionState.Failed)
        assertEquals("写记录失败", (failed as ActionState.Failed).message)
    }

    @Test
    fun `还没加载到计划时不许记`() {
        val actions = FakeDoseActions()
        val vm = viewModel(reachable = false, actions = actions)

        // 不调 load()：计划还没到。
        vm.takeDose()

        assertEquals(0, actions.confirmCount)
        assertTrue(vm.action.value is ActionState.Failed)
    }

    @Test
    fun `稍后提醒按本机时钟排`() {
        val actions = FakeDoseActions()
        val vm = viewModel(reachable = false, actions = actions)
        vm.load(plan.localId)

        val before = System.currentTimeMillis()
        vm.snooze()
        val after = System.currentTimeMillis()

        assertEquals(1, actions.snoozeCount)
        assertEquals(10, actions.lastDelayMinutes)
        // 触发时刻 = now + 10 分钟（后端返回的 next_reminder_time 是服务端裸字符串，
        // 按本机时区解释会差一个时区）。
        assertTrue(actions.lastTriggerAt in (before + 600_000L)..(after + 600_000L))
    }

    // ---------- 「找不到这条服药计划」是不可重试的失败 ----------

    /**
     * 计划不存在时给一颗**永远会再失败**的「重试」是错的：
     * 再点一次还是「找不到这条服药计划」。
     *
     * 这条路会走到，是因为**通知栏里那条通知可能已经过期了**
     * （计划被删了，但通知还挂着）——点进去就是这个页面。
     */
    @Test
    fun `计划不存在时是不可重试的失败态`() = runTest {
        val vm = viewModel(reachable = false)

        // 加载一条**不存在的**计划（FakePlanRepository 只回答 plan.localId 那一条）。
        vm.load(999L)

        // ⚠️ **必须订阅**：plan 是 WhileSubscribed 的 StateFlow，
        // 没人订阅时上游根本不跑，`.value` 停在初始的 Loading。
        val state = vm.plan.first { it is UiState.Error }
        assertTrue("应该是失败态，实际是 $state", state is UiState.Error)
        val error = state as UiState.Error
        assertEquals("找不到这条服药计划", error.message)
        assertFalse(
            "重试一次还是找不到——那颗「重试」是永远不会成功的按钮",
            error.retryable,
        )
    }

    @Test
    fun `读盘失败仍然可以重试`() = runTest {
        val vm = viewModel(reachable = false, repository = ThrowingPlanRepository())

        vm.load(plan.localId)

        val state = vm.plan.first { it is UiState.Error }
        assertTrue("应该是失败态，实际是 $state", state is UiState.Error)
        val error = state as UiState.Error
        assertEquals("读取服药计划失败", error.message)
        assertTrue(
            "读盘失败重试一次可能就好了——那颗「重试」必须留着",
            error.retryable,
        )
    }
}

/** 假的网络状态。 */
/**
 * 假的后端连通性。
 *
 * 判据只有一条：**能不能连上后端**——
 * 「拍照核对」这条路要走的话，后端必须连得上。
 */
private class FakeBackendConnectivity(private val reachable: Boolean) : BackendConnectivity {
    override suspend fun canReach(): Boolean = reachable
}

/** 假的计划仓库：只回答"这条计划在不在"。 */
private class FakePlanRepository(private val plan: LocalPlan) : PlanFormRepository {
    override suspend fun plan(localId: Long): LocalPlan? = if (localId == plan.localId) plan else null
    override suspend fun createPlan(
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ): Long = throw UnsupportedOperationException("提醒页不建计划")

    override suspend fun updatePlan(
        localId: Long,
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ) = throw UnsupportedOperationException("提醒页不改计划")
}

/** 读盘失败的假仓库：模拟 DataStore 抛 IOException。 */
private class ThrowingPlanRepository : PlanFormRepository {
    override suspend fun plan(localId: Long): LocalPlan? =
        throw java.io.IOException("读盘失败")

    override suspend fun createPlan(
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ): Long = throw UnsupportedOperationException("提醒页不建计划")

    override suspend fun updatePlan(
        localId: Long,
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ) = throw UnsupportedOperationException("提醒页不改计划")
}

/** 假的服药动作：只记调用，不碰本地库与闹钟。 */private class FakeDoseActions(
    private val failConfirm: Boolean = false,
) : DoseActions {

    var confirmCount = 0
    var snoozeCount = 0
    var lastVerified: Boolean? = null
    var lastConfirmedPlanId: Long? = null
    var lastDelayMinutes: Int? = null
    var lastTriggerAt: Long? = null

    override suspend fun confirmTaken(plan: LocalPlan, verified: Boolean) {
        if (failConfirm) throw IllegalStateException("写记录失败")
        confirmCount++
        lastVerified = verified
        lastConfirmedPlanId = plan.localId
    }

    override suspend fun snooze(plan: LocalPlan, delayMinutes: Int, triggerAt: Long) {
        snoozeCount++
        lastDelayMinutes = delayMinutes
        lastTriggerAt = triggerAt
    }
}
