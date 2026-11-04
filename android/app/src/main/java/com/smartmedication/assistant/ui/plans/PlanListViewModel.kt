package com.smartmedication.assistant.ui.plans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.domain.model.PlanSummary
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.state.LoadController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PlanListViewModel(
    private val repository: PlanRepository,
    private val syncReminders: suspend () -> Unit,
) : ViewModel() {

    private val controller = LoadController<List<PlanSummary>>(viewModelScope, repository::loadPlans)

    val plans: StateFlow<UiState<List<PlanSummary>>> = controller.state
    val isRefreshing: StateFlow<Boolean> = controller.isRefreshing

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        controller.load()
    }

    fun refresh() = controller.refresh()

    /** 页面回到前台时的静默刷新：不闪加载态，失败时保留旧内容。 */
    fun reloadSilently() = controller.reloadSilently()

    fun retry() = controller.load()

    fun delete(planId: Int) {
        viewModelScope.launch {
            try {
                repository.deletePlan(planId)
            } catch (e: ApiException) {
                _message.value = e.message
                return@launch
            }

            // 删掉的计划不该再响。取消闹钟失败要说给用户听，
            // 不能静默——否则用户以为删干净了，其实还会被提醒。
            val warning = try {
                syncReminders()
                null
            } catch (e: ApiException) {
                "计划已删除，但提醒没有取消，请到设置里检查"
            }

            // 用静默刷新：load() 在有请求在飞时会被直接跳过，列表会暂时还显示着已删的计划。
            controller.reloadSilently()
            _message.value = warning ?: "已删除服药计划"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
