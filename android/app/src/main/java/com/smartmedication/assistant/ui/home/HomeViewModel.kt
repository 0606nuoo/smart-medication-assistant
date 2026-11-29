package com.smartmedication.assistant.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.sync.SyncStatus
import com.smartmedication.assistant.domain.TodayPlanner
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.components.asResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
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
    /** 下一次服药的本地日期；null = 已经没有下一次。 */
    val nextDoseDate: LocalDate? = null,
    /** 下一次服药对应的计划；用来显示那天的服药时间。 */
    val nextDosePlan: LocalPlan? = null,
)

/**
 * 首页 ViewModel。
 *
 * **数据来自本地库**，不是后端：断网时首页照样能显示今天该吃什么药。
 *
 * **网络出问题不是"加载失败"**——那表现为「N 项待同步」的提示条，不是一张错误页。
 * 但**本地库读不出来**是真的失败（DataStore 读盘抛 IOException）：
 * 那时候绝不能显示「今日无服药计划」——那是替老人断言"今天不用吃药"，
 * 假终态比慢一拍严重得多。所以失败一律走 [UiState.Error] + 一颗真的能重试的按钮。
 *
 * 三态都在：首帧是 [UiState.Loading]（本地库还没读出来），
 * 「没取到 ≠ 确实没有」这条一点没松。
 */
@OptIn(ExperimentalCoroutinesApi::class)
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

    /**
     * 重新读本地库的触发器。
     *
     * 与 [tick] 不是一回事：
     * - [tick] = 回到前台重算「下一顿」（数据没变，是"现在几点"变了）；
     * - [reload] = 真的重读一次本地库（失败之后的那颗「重试」）。
     *
     * 失败时上游的流已经终止了，光敲 tick 是救不回来的——
     * 必须让整条链**重新订阅**一次。
     */
    private val reload = MutableStateFlow(0)

    val state: StateFlow<UiState<HomeData>> =
        reload
            .flatMapLatest {
                // 异常要在**每一条分支上**变成值（asResult）：
                // 放在 combine 外面的话，上游一失败整条流就终止，
                // 错误态永远传不到界面，`reload` 再怎么加也传不下去。
                combine(
                    plans.asResult(),
                    records.asResult(),
                    tick,
                ) { planResult, recordResult, _ ->
                    planResult to recordResult
                }
            }
            .map { (planResult, recordResult) ->
                val failure = planResult.exceptionOrNull() ?: recordResult.exceptionOrNull()
                if (failure != null) {
                    // **固定的中文文案**：异常原文可能是文件路径或系统消息，
                    // 老人看不懂。异常原文对排查有用，但不该直接怼到界面上
                    // （与提醒页的「读取服药记录失败」保持一致）。
                    UiState.Error(
                        if (planResult.exceptionOrNull() != null) {
                            "读取本地服药计划失败"
                        } else {
                            "读取服药记录失败"
                        },
                    )
                } else {
                    val planList = planResult.getOrThrow()
                    val recordList = recordResult.getOrThrow()
                    val now = LocalDateTime.now()
                    val today = now.toLocalDate()
                    val todayNext = TodayPlanner.nextDose(planList, recordList, now)
                    val futureNext = planList
                        .mapNotNull { plan ->
                            val date = plan.repeat.nextDoseOnOrAfter(today.plusDays(1))
                                ?: return@mapNotNull null
                            plan to date
                        }
                        .minWithOrNull(
                            compareBy<Pair<LocalPlan, LocalDate>>(
                                { it.second },
                                { it.first.time },
                                { it.first.localId },
                            ),
                        )
                    UiState.Ready(
                        HomeData(
                            date = TodayPlanner.today(now),
                            nextPlan = todayNext,
                            entries = TodayPlanner.todayEntries(planList, recordList, now),
                            nextDoseDate = todayNext?.let { today } ?: futureNext?.second,
                            nextDosePlan = todayNext ?: futureNext?.first,
                        ),
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = UiState.Loading,
            )

    /**
     * 重试：重新读一次本地库。
     *
     * 失败后那颗「重试」按钮调的就是它——**真的重新读**，
     * 不是一颗点了没反应的按钮。
     */
    fun retry() {
        reload.value = reload.value + 1
    }

    /** 重新计算「下一顿」（回到前台时调）。 */
    fun refresh() {
        tick.value = System.currentTimeMillis()
    }
}
