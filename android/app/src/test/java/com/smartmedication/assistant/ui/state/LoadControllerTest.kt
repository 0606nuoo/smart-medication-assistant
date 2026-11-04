package com.smartmedication.assistant.ui.state

import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 加载状态机的三条不变量。
 *
 * 这些不变量保护的是"假终态"——在还没加载时显示"今日无服药计划"，
 * 那是在替老人断言"今天不用吃药"，比慢一拍严重得多。
 */
class LoadControllerTest {

    @Test
    fun `初始状态是加载中`() = runTest {
        val controller = LoadController<String>(this) { "data" }

        assertTrue(controller.state.value is UiState.Loading)
    }

    @Test
    fun `load 在请求返回前就同步切到加载中`() = runTest {
        val gate = CompletableDeferred<String>()
        val controller = LoadController<String>(this) { gate.await() }

        controller.load()

        // 请求还在飞，状态已经是 Loading —— 首帧就能转圈。
        assertTrue(controller.state.value is UiState.Loading)

        gate.complete("data")
        advanceUntilIdle()
        assertEquals(UiState.Ready("data"), controller.state.value)
    }

    @Test
    fun `成功后是 Ready`() = runTest {
        val controller = LoadController<String>(this) { "data" }

        controller.load()
        advanceUntilIdle()

        assertEquals(UiState.Ready("data"), controller.state.value)
    }

    @Test
    fun `失败后是 Error 且带后端的中文`() = runTest {
        val controller = LoadController<String>(this) {
            throw ApiException("网络连接失败，请检查网络后重试")
        }

        controller.load()
        advanceUntilIdle()

        val state = controller.state.value
        assertTrue(state is UiState.Error)
        assertEquals("网络连接失败，请检查网络后重试", (state as UiState.Error).message)
    }

    @Test
    fun `连点不会叠出第二条请求`() = runTest {
        var calls = 0
        val gate = CompletableDeferred<String>()
        val controller = LoadController<String>(this) {
            calls++
            gate.await()
        }

        controller.load()
        controller.load()
        controller.load()
        advanceUntilIdle()

        assertEquals(1, calls)

        // 把挂着的请求收尾，别让 runTest 觉得有未完成的协程。
        gate.complete("data")
        advanceUntilIdle()
    }

    @Test
    fun `静默刷新失败时保留旧内容`() = runTest {
        var shouldFail = false
        val controller = LoadController<String>(this) {
            if (shouldFail) throw ApiException("网络连接失败，请检查网络后重试")
            "data"
        }

        controller.load()
        advanceUntilIdle()
        assertEquals(UiState.Ready("data"), controller.state.value)

        // 回到前台时静默刷新，恰好网络不通。
        shouldFail = true
        controller.reloadSilently()
        advanceUntilIdle()

        // 正在看的数据比一次网络抖动重要，不能把整页换成错误页。
        assertEquals(UiState.Ready("data"), controller.state.value)
    }

    @Test
    fun `下拉刷新时已经有内容就不清空画面`() = runTest {
        val gate = CompletableDeferred<String>()
        var useGate = false
        val controller = LoadController<String>(this) {
            if (useGate) gate.await() else "旧内容"
        }

        controller.load()
        advanceUntilIdle()
        assertEquals(UiState.Ready("旧内容"), controller.state.value)

        useGate = true
        controller.refresh()

        // 请求还在飞，但画面**没有被清空**——下拉刷新不该让整页变成"加载中"，
        // 否则那个小指示器自己都看不见。
        assertTrue(controller.state.value is UiState.Ready)

        gate.complete("新内容")
        advanceUntilIdle()
        assertEquals(UiState.Ready("新内容"), controller.state.value)
    }
}
