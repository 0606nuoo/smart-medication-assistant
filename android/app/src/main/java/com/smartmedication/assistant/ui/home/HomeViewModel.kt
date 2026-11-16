package com.smartmedication.assistant.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.sync.SyncStatus
import com.smartmedication.assistant.domain.TodayPlanner
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDateTime

/**
 * 首页的内容（本地库算出来的）。
 *
 * 名字不叫 `HomeContent`——那已经是同包里那个可组合函数（内容组合子）的名字了，
 * 同名会让人分不清"数据"和"界面"。
 */
data class HomeData(
    /** `yyyy-MM-dd`。 */
    val date: String,
    /** 下一顿；null = 今天确实没有要吃的药。 */
    val nextPlan: LocalPlan?,
    val entries: List<LocalTodayEntry>,
)

/**
 * 首页 ViewModel。
 *
 * **数据来自本地库**，不是后端：断网时首页照样能显示今天该吃什么药。
 * 所以这里没有"加载失败"这一态——网络出问题表现为「N 项待同步」的提示条，
 * 而不是一张错误页。
 *
 * 三态还在：首帧是 [UiState.Loading]（本地库还没读出来），
 * 「没取到 ≠ 确实没有」这条一点没松。
 */
class HomeViewModel(
    plans: Flow<List<LocalPlan>>,
    records: Flow<List<LocalDoseRecord>>,
    val syncStatus: StateFlow<SyncStatus>,
) : ViewModel() {

    /**
     * 触发重新计算。
     *
     * 本地数据不变时流不会重新发射，但"现在几点"变了——挑下一顿的结果
     * 可能变（虽然大多数时候不变）。回到前台时敲一下，重新算一遍。
     */
    private val tick = MutableStateFlow(System.currentTimeMillis())

    val state: StateFlow<UiState<HomeData>> =
        combine(plans, records, tick) { planList, recordList, _ ->
            val now = LocalDateTime.now()
            HomeData(
                date = TodayPlanner.today(now),
                nextPlan = TodayPlanner.nextDose(planList, recordList, now),
                entries = TodayPlanner.todayEntries(planList, recordList, now),
            )
        }
            .map { UiState.Ready(it) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = UiState.Loading,
            )

    /** 重新计算（回到前台时调）。 */
    fun refresh() {
        tick.value = System.currentTimeMillis()
    }
}
