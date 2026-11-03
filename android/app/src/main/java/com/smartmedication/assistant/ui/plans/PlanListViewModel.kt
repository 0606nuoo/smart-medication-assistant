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
                // 删掉的计划不该再响。
                runCatching { syncReminders() }
                _message.value = "已删除服药计划"
                controller.load()
            } catch (e: ApiException) {
                _message.value = e.message
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
