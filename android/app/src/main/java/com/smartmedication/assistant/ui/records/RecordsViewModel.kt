package com.smartmedication.assistant.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.repo.RecordsRepository
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.state.LoadController
import kotlinx.coroutines.flow.StateFlow

class RecordsViewModel(repository: RecordsRepository) : ViewModel() {

    private val controller = LoadController<List<RecordsGroup>>(viewModelScope, repository::loadRecords)

    val state: StateFlow<UiState<List<RecordsGroup>>> = controller.state
    val isRefreshing: StateFlow<Boolean> = controller.isRefreshing

    init {
        controller.load()
    }

    fun load() = controller.load()

    fun refresh() = controller.refresh()

    /** 页面回到前台时的静默刷新：不闪加载态，失败时保留旧内容。 */
    fun reloadSilently() = controller.reloadSilently()
}
