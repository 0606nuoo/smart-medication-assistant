package com.smartmedication.assistant.ui.reminder

import com.smartmedication.assistant.data.net.NetworkMonitor
import com.smartmedication.assistant.data.repo.DoseActions
import com.smartmedication.assistant.data.repo.PlanFormRepository
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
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
        online: Boolean,
        actions: DoseActions = FakeDoseActions(),
        records: MutableStateFlow<List<LocalDoseRecord>> = MutableStateFlow(emptyList()),
    ) = ReminderViewModel(
        planRepository = FakePlanRepository(plan),
        doseActions = actions,
        networkMonitor = FakeNetworkMonitor(online),
        snoozeMinutesProvider = { 10 },
        records = records,
    )

    @Test
    fun `有网点已服用要去拍照核对页`() {
        val actions = FakeDoseActions()
        val vm = viewModel(online = true, actions = actions)
        vm.load(plan.localId)

        vm.takeDose()

        assertEquals(ActionState.OpenVerify, vm.action.value)
        // 有网就不能跳过核对：一条记录都还没写。
        assertEquals(0, actions.confirmCount)
    }

    @Test
    fun `断网点已服用直接确认并记成未核对`() {
        val actions = FakeDoseActions()
        val vm = viewModel(online = false, actions = actions)
        vm.load(plan.localId)

        vm.takeDose()

        assertEquals(1, actions.confirmCount)
        // 没核对过就如实记 false——不能给后端记一个"核对过"的假账。
        assertEquals(false, actions.lastVerified)
        assertEquals(plan.localId, actions.lastConfirmedPlanId)
        val done = vm.action.value
        assertTrue(done is ActionState.Done)
        assertEquals("已记录；当前无网络，未拍照核对", (done as ActionState.Done).message)
    }

    @Test
    fun `断网但写记录失败要报失败不能假装记上了`() {
        val actions = FakeDoseActions(failConfirm = true)
        val vm = viewModel(online = false, actions = actions)
        vm.load(plan.localId)

        vm.takeDose()

        val failed = vm.action.value
        assertTrue(failed is ActionState.Failed)
        assertEquals("写记录失败", (failed as ActionState.Failed).message)
    }

    @Test
    fun `还没加载到计划时不许记`() {
        val actions = FakeDoseActions()
        val vm = viewModel(online = false, actions = actions)

        // 不调 load()：计划还没到。
        vm.takeDose()

        assertEquals(0, actions.confirmCount)
        assertTrue(vm.action.value is ActionState.Failed)
    }

    @Test
    fun `稍后提醒按本机时钟排`() {
        val actions = FakeDoseActions()
        val vm = viewModel(online = false, actions = actions)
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
}

/** 假的网络状态。 */
private class FakeNetworkMonitor(private val online: Boolean) : NetworkMonitor {
    override fun isOnline(): Boolean = online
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

/** 假的服药动作：只记调用，不碰本地库与闹钟。 */
private class FakeDoseActions(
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
