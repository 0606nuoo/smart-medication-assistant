package com.smartmedication.assistant.ui.plans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 服药计划列表。
 *
 * 数据来自**本地库**：断网也能看、也能删（删完排队同步给后端）。
 */
class PlanListViewModel(
    private val repository: PlanRepository,
) : ViewModel() {

    /**
     * 计划列表。
     *
     * **首帧是 `Loading`**：本地库还没读出来的时候不能显示「还没有服药计划」——
     * 「没取到」不等于「确实没有」。
     */
    val plans: StateFlow<UiState<List<LocalPlan>>> = repository.plans()
        .map { UiState.Ready(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UiState.Loading,
        )

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * 删一条计划。
     *
     * 本地删完立刻生效，闹钟重排与同步在仓库里做（`PlanRepository`）。
     */
    fun delete(planLocalId: Long) {
        viewModelScope.launch {
            runCatching { repository.deletePlan(planLocalId) }
                .onFailure { _message.value = it.message ?: "删除失败，请稍后重试" }
                .onSuccess { _message.value = "已删除服药计划" }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
