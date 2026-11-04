package com.smartmedication.assistant.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.repo.TodayRepository
import com.smartmedication.assistant.domain.model.TodayPlan
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.state.LoadController
import kotlinx.coroutines.flow.StateFlow

class HomeViewModel(repository: TodayRepository) : ViewModel() {

    private val controller = LoadController<TodayPlan>(viewModelScope, repository::loadToday)

    val state: StateFlow<UiState<TodayPlan>> = controller.state
    val isRefreshing: StateFlow<Boolean> = controller.isRefreshing

    init {
        controller.load()
    }

    fun load() = controller.load()

    fun refresh() = controller.refresh()

    /** 页面回到前台时的静默刷新：不闪加载态，失败时保留旧内容。 */
    fun reloadSilently() = controller.reloadSilently()
}
