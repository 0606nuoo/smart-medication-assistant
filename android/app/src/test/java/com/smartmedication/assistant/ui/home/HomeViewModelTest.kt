package com.smartmedication.assistant.ui.home

import com.smartmedication.assistant.data.sync.SyncStatus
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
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
    ) = HomeViewModel(
        plans = plans,
        records = records,
        syncStatus = MutableStateFlow(SyncStatus()),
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
}
