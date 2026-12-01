package com.smartmedication.assistant.ui.home

import com.smartmedication.assistant.data.prefs.AlarmStateEntry
import com.smartmedication.assistant.data.sync.SyncStatus
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/**
 * 首页的「加载失败 + 重试」。
 *
 * 钉住三件事：
 * - 读得到本地库 → 内容态；
 * - 读不到 → **失败态**，绝不能降级成「今日无服药计划」
 *   （那是替老人断言"今天不用吃药"，假终态比慢一拍严重得多）；
 * - 失败之后那颗「重试」要**真的重读一次本地库**，能从失败回到内容。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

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
        title = "早间服药",
        time = "08:00",
        medicines = listOf(LocalMedicine(name = "阿司匹林肠溶片", count = 1)),
    )

    private fun viewModel(
        plans: Flow<List<LocalPlan>>,
        records: Flow<List<LocalDoseRecord>> = flowOf(emptyList()),
        alarmState: Flow<Map<Long, AlarmStateEntry>> = flowOf(emptyMap()),
    ) = HomeViewModel(
        plans = plans,
        records = records,
        syncStatus = MutableStateFlow(SyncStatus()),
        alarmState = alarmState,
        // ⚠️ **不能用默认的周期 ticker**：`runTest` 推进虚拟时间，
        // 无限循环的 ticker 会让测试永远跑不完。只发一次 = 「不敲」。
        ticks = flowOf(0L),
    )

    /** 等状态走到内容态。 */
    private suspend fun HomeViewModel.awaitReady(): UiState<HomeData> =
        state.first { it is UiState.Ready }

    /** 等状态走到失败态。 */
    private suspend fun HomeViewModel.awaitError(): UiState<HomeData> =
        state.first { it is UiState.Error }

    @Test
    fun `本地库读得到时状态是 Ready`() = runTest {
        val vm = viewModel(plans = flowOf(listOf(plan)))

        val state = vm.awaitReady()

        assertTrue("读得到就该是内容态，实际是 $state", state is UiState.Ready)
        val data = (state as UiState.Ready).data
        assertEquals("今天的计划要有一条", 1, data.entries.size)
        assertEquals("早间服药", data.entries.first().title)
        assertNotNull("下一顿应该算得出来", data.nextPlan)
    }

    @Test
    fun `计划流抛异常时是失败态而不是空计划`() = runTest {
        val vm = viewModel(plans = flow { throw IOException("读盘失败") })

        val state = vm.awaitError()

        assertTrue("读盘失败就该是失败态，实际是 $state", state is UiState.Error)
        assertFalse(
            "失败绝不能显示成「今日无服药计划」——那是替老人断言今天不用吃药",
            state is UiState.Ready,
        )
    }

    @Test
    fun `记录流抛异常时是失败态`() = runTest {
        val vm = viewModel(
            plans = flowOf(listOf(plan)),
            records = flow { throw IOException("读盘失败") },
        )

        val state = vm.awaitError()

        assertTrue("记录读不出来也是失败，实际是 $state", state is UiState.Error)
        assertFalse(
            "失败绝不能显示成「今日无服药计划」",
            state is UiState.Ready,
        )
    }

    @Test
    fun `重试后能从失败回到内容`() = runTest {
        val broken = MutableStateFlow(true)
        val vm = viewModel(
            plans = flow {
                if (broken.value) throw IOException("读盘失败")
                emit(listOf(plan))
            },
        )

        val failed = vm.awaitError()
        assertTrue("先得是失败态，实际是 $failed", failed is UiState.Error)

        // 本地库恢复正常，再点那颗「重试」。
        broken.value = false
        vm.retry()

        val recovered = vm.awaitReady()
        assertTrue("重试后应该回到内容态，实际是 $recovered", recovered is UiState.Ready)
    }

    /**
     * `refresh` 与 `retry` 是两件事：
     * - `refresh` = 回到前台重算「下一顿」（数据没变，**不重读**本地库）；
     * - `retry` = 真的重读一次本地库。
     *
     * 混成一件的后果：回到前台就把本地库重读一遍（白花钱），
     * 或者「重试」只是重算（读盘失败时永远好不了）。
     */
    @Test
    fun `refresh 只重算不重读本地库，retry 才重读`() = runTest {
        val subscriptions = AtomicInteger(0)
        val vm = viewModel(
            plans = flow {
                val id = subscriptions.incrementAndGet()
                emit(listOf(plan.copy(localId = id.toLong())))
            },
        )

        vm.awaitReady()
        assertEquals("首帧读一次本地库", 1, subscriptions.get())

        vm.refresh()
        assertEquals("refresh 只是重算，不该重读本地库", 1, subscriptions.get())
        assertTrue("重算之后仍然是内容态", vm.state.value is UiState.Ready)

        vm.retry()
        val reread = vm.state.first {
            it is UiState.Ready && it.data.nextPlan?.localId == 2L
        }
        assertTrue("重试之后要重新读到本地库", reread is UiState.Ready)
        assertEquals("retry 要真的重读本地库", 2, subscriptions.get())
    }

    @Test
    fun `今天不是服药日时给出下一次的日期和时间`() = runTest {
        val tomorrow = LocalDate.now().plusDays(1)
        val weekday = tomorrow.dayOfWeek.value
        val weeklyPlan = plan.copy(
            repeat = RepeatRule(
                type = RepeatType.WEEKLY,
                daysOfWeek = setOf(weekday),
            ),
        )
        val vm = viewModel(plans = flowOf(listOf(weeklyPlan)))

        val state = vm.awaitReady()
        val data = (state as UiState.Ready).data

        assertEquals("今天不是服药日就不该有下一顿", null, data.nextPlan)
        assertEquals("下一次应该在下一次该吃的星期", tomorrow, data.nextDoseDate)
        assertEquals("下一次应该还能看到计划时间", "08:00", data.nextDosePlan?.time)
    }

    // ---------- 「没有计划」与「今天不是服药日」是**两件事** ----------

    @Test
    fun `一条计划都没有时给出空列表并说清没有计划`() = runTest {
        val vm = viewModel(plans = flowOf(emptyList()))

        val data = (vm.awaitReady() as UiState.Ready).data

        assertTrue("今天确实没有要吃的药", data.entries.isEmpty())
        assertFalse(
            "一条计划都没有 → 首页要给建计划的入口（hasPlans = false）",
            data.hasPlans,
        )
    }

    @Test
    fun `今天不是服药日时今日列表为空但仍然有计划`() = runTest {
        val tomorrow = LocalDate.now().plusDays(1)
        val weeklyPlan = plan.copy(
            repeat = RepeatRule(
                type = RepeatType.WEEKLY,
                daysOfWeek = setOf(tomorrow.dayOfWeek.value),
            ),
        )
        val vm = viewModel(plans = flowOf(listOf(weeklyPlan)))

        val data = (vm.awaitReady() as UiState.Ready).data

        assertTrue("今天不是服药日 → 今日列表为空", data.entries.isEmpty())
        assertTrue(
            "计划是有的 → 首页不该给「添加计划」的入口（hasPlans = true）",
            data.hasPlans,
        )
    }

    // ---------- 已经响过提醒的那一顿 ----------

    /**
     * 「这一顿今天已经响过提醒」是**与时钟无关**的事实。
     *
     * 闸门（[com.smartmedication.assistant.domain.DoseWindow]）要同时看
     * 「列表算出来那天」与「点击那一刻的实时时钟」——两个时钟一旦不一致
     * （系统时间变了、列表是旧的）就会判错，
     * 于是**刚发了通知的那一行**被说成「还没到 xx 的服药时间」。
     *
     * 首页靠这个集合绕开那类误判。
     */
    @Test
    fun `今天已经响过提醒的计划进 remindedPlanIds`() = runTest {
        val today = LocalDate.now().toString()
        val vm = viewModel(
            plans = flowOf(listOf(plan)),
            alarmState = flowOf(
                mapOf(
                    1L to AlarmStateEntry(
                        scheduledTime = "08:00",
                        nextTriggerAt = 0L,
                        handledDate = today,
                    ),
                ),
            ),
        )

        val data = (vm.awaitReady() as UiState.Ready).data

        assertTrue("响过提醒的计划要能查到", 1L in data.remindedPlanIds)
    }

    @Test
    fun `昨天响过的计划不算今天响过`() = runTest {
        val yesterday = LocalDate.now().minusDays(1).toString()
        val vm = viewModel(
            plans = flowOf(listOf(plan)),
            alarmState = flowOf(
                mapOf(
                    1L to AlarmStateEntry(
                        scheduledTime = "08:00",
                        nextTriggerAt = 0L,
                        handledDate = yesterday,
                    ),
                ),
            ),
        )

        val data = (vm.awaitReady() as UiState.Ready).data

        assertFalse("昨天响过的不算今天响过", 1L in data.remindedPlanIds)
    }

    // ---------- 稍后提醒：这一顿的时刻被推走了 ----------

    /**
     * 老人点了「10 分钟后提醒」之后，首页得让他看见**推到几点**。
     *
     * 不显示的话，界面说 08:00、闹钟 08:10 响——两句话打架，
     * 老人不知道该按哪个时间准备。
     */
    @Test
    fun `推延之后首页显示推延后的时间`() = runTest {
        val today = LocalDate.now()
        val records = flowOf(
            listOf(
                LocalDoseRecord(
                    localId = 1L,
                    planLocalId = plan.localId,
                    titleSnapshot = plan.title,
                    date = today.toString(),
                    time = plan.time,
                    status = DoseStatus.PENDING,
                    delayMinutes = 10,
                    snoozeUntil = today.atTime(8, 10)
                        .atZone(ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli(),
                )
            )
        )
        val vm = viewModel(plans = flowOf(listOf(plan)), records = records)

        val data = (vm.awaitReady() as UiState.Ready).data

        val entry = data.entries.single()
        assertEquals("08:00", entry.time)
        assertEquals("08:10", entry.delayedTime)
        assertEquals("08:10", data.nextTiming?.effectiveTime)
        assertTrue("卡片要标出这是推迟过的", data.nextTiming?.delayed == true)
        assertEquals("原定时刻也要留着", "08:00", data.nextTiming?.scheduledTime)
    }

    @Test
    fun `没推延时首页不标推迟`() = runTest {
        val vm = viewModel(plans = flowOf(listOf(plan)))

        val data = (vm.awaitReady() as UiState.Ready).data

        assertNull(data.entries.single().delayedTime)
        assertFalse(data.nextTiming?.delayed == true)
    }

    // ---------- 周期 ticker：不能泄漏 ----------

    /**
     * **重试之后不能多出一个 ticker**。
     *
     * 周期 ticker 是**冷流**：每次被订阅就起一个循环。
     * `reload.flatMapLatest { … }` 在重试时会**重新订阅**整条链——
     * 若旧的那次订阅没被取消，就会有**两个 ticker 同时在跑**，
     * 每一个都把整个首页重算一遍（白耗电），而且越点越糟。
     *
     * 这条测试用「同时活着的订阅数」把它钉住：**稳态下只有一个**。
     *
     * ⚠️ **只断言稳态**：取消旧订阅是异步的，
     * 「新的已经起来、旧的还没取消完」那一瞬有两个是正常的（毫秒级），
     * 拿它当断言会变成一条会偶发红的假测试。
     */
    @Test
    fun `重试之后周期 ticker 不会多出一份`() = runTest {
        // ⚠️ **必须用 AtomicInteger**：这个计数器是被**后台线程**改的
        // （HomeViewModel 的上游被 `flowOn(Dispatchers.Default)` 挪到了真实线程上），
        // 普通 `var` 没有可见性保证 —— 测试线程可能读到旧值
        // （本机一直过，CI 上红过一次）。
        val active = AtomicInteger(0)
        val ticks = flow {
            active.incrementAndGet()
            try {
                emit(System.currentTimeMillis())
                // 一直挂着，直到被取消（不发新值，也不占虚拟时间）。
                kotlinx.coroutines.awaitCancellation()
            } finally {
                active.decrementAndGet()
            }
        }
        val vm = HomeViewModel(
            plans = flowOf(listOf(plan)),
            records = flowOf(emptyList()),
            syncStatus = MutableStateFlow(SyncStatus()),
            alarmState = flowOf(emptyMap()),
            ticks = ticks,
        )

        vm.awaitReady()
        awaitSteady(active)
        assertEquals("首帧一个 ticker", 1, active.get())

        // 重试 = 重新订阅整条链（换上游）
        vm.retry()
        vm.awaitReady()
        awaitSteady(active)

        assertEquals(
            "重试后旧的那份 ticker 必须被取消，不能两份同时跑",
            1,
            active.get(),
        )
    }

    /**
     * 等订阅数**稳定**下来再断言。
     *
     * ⚠️ 上游跑在 `flowOn(Dispatchers.Default)` 的**真实线程**上，
     * 「旧订阅取消完」与「新订阅建立」之间有一瞬（计数会短暂掉到 0）。
     * 断言必须等它稳下来 —— **这正是这条测试要断言的东西**（稳态只有一个）。
     *
     * 用真实的等待：`runTest` 的**虚拟时间**管不到真实线程上的后台任务
     * （`delay` 在虚拟时间里是瞬移的，等不到那边真的跑完）。
     */
    private suspend fun awaitSteady(active: AtomicInteger) {
        val deadline = System.currentTimeMillis() + 5_000
        while (active.get() != 1 && System.currentTimeMillis() < deadline) {
            withContext(Dispatchers.IO) { delay(10) }
        }
    }
}
