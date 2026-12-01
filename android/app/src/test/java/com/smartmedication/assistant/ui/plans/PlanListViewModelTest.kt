package com.smartmedication.assistant.ui.plans

import com.smartmedication.assistant.data.repo.PlanListSource
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * 服药计划列表页的失败态。
 *
 * 钉住一条：**失败文案是固定的中文，不许透出异常原文**。
 *
 * ⚠️ 异常原文可能是本地库 JSON 的一角——那是**健康数据**
 * （服药计划里写着吃的是什么药）。写日志也一样不行：
 * 排查用得上的是**异常类型**，不是消息本身。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanListViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `读盘失败时给固定的中文文案而不是异常原文`() = runTest {
        val vm = PlanListViewModel(
            FakePlanListSource(plans = flow { throw IOException("坏 JSON：{\"title\":\"降压药\"}") }),
        )

        val state = vm.plans.first { it is UiState.Error }
        val error = state as UiState.Error

        assertEquals("读取服药计划失败", error.message)
        assertFalse(
            "异常原文可能带本地库内容（健康数据），不能透给老人",
            error.message.contains("降压药"),
        )
    }

    @Test
    fun `读盘失败时那颗重试必须留着`() = runTest {
        val vm = PlanListViewModel(
            FakePlanListSource(plans = flow { throw IOException("读盘失败") }),
        )

        val state = vm.plans.first { it is UiState.Error }
        val error = state as UiState.Error

        assertTrue(
            "读盘失败重试一次可能就好了——那颗「重试」必须留着",
            error.retryable,
        )
    }

    @Test
    fun `读得到时是内容态`() = runTest {
        val vm = PlanListViewModel(FakePlanListSource(plans = flowOf(emptyList())))

        val state = vm.plans.first { it is UiState.Ready }

        assertTrue(state is UiState.Ready)
    }
}

/** 假的数据源：只回答「读计划」这一件事。 */
private class FakePlanListSource(
    private val plans: Flow<List<LocalPlan>>,
) : PlanListSource {
    override fun plans(): Flow<List<LocalPlan>> = plans
    override suspend fun deletePlan(localId: Long) = Unit
}
