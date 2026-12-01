package com.smartmedication.assistant.ui.records

import com.smartmedication.assistant.data.repo.RecordsSource
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * 服药记录页的失败态。
 *
 * 钉住一条：**失败文案是固定的中文，不许透出异常原文**。
 *
 * ⚠️ 异常原文可能是本地库 JSON 的一角——那是**健康数据**
 * （服药计划与服药记录）。把它怼到老人眼前不合适，
 * 写进日志也一样不行（AGENTS：日志里不许出现本地库的内容）。
 * 排查用得上的是**异常类型**，不是消息本身。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordsViewModelTest {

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
        // 异常消息里模拟一段「本地库 JSON 片段」——真实情况就是这样。
        val vm = RecordsViewModel(
            FakeRecordsSource(flow { throw IOException("坏 JSON：{\"title\":\"降压药\"}") }),
        )

        val state = vm.state.first { it is UiState.Error }
        val error = state as UiState.Error

        assertEquals("读取服药记录失败", error.message)
        assertFalse(
            "异常原文可能带本地库内容（健康数据），不能透给老人",
            error.message.contains("降压药"),
        )
    }

    @Test
    fun `读盘失败时那颗重试必须留着`() = runTest {
        val vm = RecordsViewModel(FakeRecordsSource(flow { throw IOException("读盘失败") }))

        val state = vm.state.first { it is UiState.Error }
        val error = state as UiState.Error

        assertTrue(
            "读盘失败重试一次可能就好了——那颗「重试」必须留着",
            error.retryable,
        )
    }

    @Test
    fun `读得到时是内容态`() = runTest {
        val vm = RecordsViewModel(FakeRecordsSource(flowOf(emptyList())))

        val state = vm.state.first { it is UiState.Ready }

        assertTrue(state is UiState.Ready)
    }
}

/** 假的数据源：只回答「读记录」这一件事。 */
private class FakeRecordsSource(
    private val records: Flow<List<LocalDoseRecord>>,
) : RecordsSource {
    override fun records(): Flow<List<LocalDoseRecord>> = records
}
