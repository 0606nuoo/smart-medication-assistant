package com.smartmedication.assistant.ui.state

import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 一个可复用的加载状态机。
 *
 * 三条不变量（与 Flutter 版 `Provider` 逐条对应）：
 *
 * 1. **状态同步切换**：`load()` 在发起请求**之前**就把状态置成 [UiState.Loading]，
 *    首帧就能转圈，而不是先闪一下"没数据"。
 * 2. **连点不叠请求**：上一次加载还在飞时，再点重试直接返回。弱网下多叠几条
 *    悬挂请求既拖慢页面又拿不到想要的结果。
 * 3. **旧响应不覆盖新数据**：用递增的请求序号作令牌，晚返回的旧请求被丢弃。
 */
class LoadController<T>(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> T,
) {
    private val _state = MutableStateFlow<UiState<T>>(UiState.Loading)
    val state: StateFlow<UiState<T>> = _state.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)

    /** 仅在下拉刷新时为 true；首屏加载不算刷新。 */
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private var loadJob: Job? = null
    private var requestSeq = 0

    /** 首次加载 / 重试。不带下拉刷新的动画。 */
    fun load() {
        if (loadJob?.isActive == true) return
        startLoad()
    }

    /** 下拉刷新。 */
    fun refresh() {
        if (loadJob?.isActive == true) return
        _isRefreshing.value = true
        startLoad()
    }

    private fun startLoad() {
        val token = ++requestSeq
        _state.value = UiState.Loading
        loadJob = scope.launch {
            try {
                val data = fetch()
                if (token != requestSeq) return@launch
                _state.value = UiState.Ready(data)
            } catch (e: ApiException) {
                // 只 catch ApiException：其余异常只可能是代码 bug，
                // 不该拿英文糊弄老人，也不该被当成"网络失败"掩盖过去。
                if (token != requestSeq) return@launch
                _state.value = UiState.Error(e.message)
            } finally {
                if (token == requestSeq) _isRefreshing.value = false
            }
        }
    }
}
