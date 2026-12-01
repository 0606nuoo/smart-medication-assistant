package com.smartmedication.assistant.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.prefs.AlarmStateEntry
import com.smartmedication.assistant.data.sync.SyncStatus
import com.smartmedication.assistant.domain.DoseRecordIndex
import com.smartmedication.assistant.domain.DoseTiming
import com.smartmedication.assistant.domain.TodayPlanner
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.components.asResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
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
    /**
     * 卡片显示的那一顿**现在是几点**。
     *
     * 老人点了「10 分钟后提醒」之后，这一顿从 08:00 变成 08:10——
     * 卡片要显示 **08:10**，并标出「原定 08:00 · 已推迟」。
     * 判定只有一个入口：[com.smartmedication.assistant.domain.DoseTiming]。
     */
    val nextTiming: DoseTiming? = null,
    /**
     * **今天已经响过提醒**（或已被处理）的那些计划。
     *
     * 这是**与时钟无关**的事实：通知都发了，这一行就一定进得去。
     *
     * ⚠️ 「已被处理」也包括**被「稍后提醒」顶替**（排稍后提醒时也会写
     * `handledDate`）——用户刚自己点过「10 分钟后提醒」，这一行当然进得去。
     *
     * 首页的时间闸门（[DoseWindow]）要同时看「列表算出来那天」
     * 与「点击那一刻的实时时钟」——两个时钟一旦不一致
     * （系统时间变了、列表是旧的）就会判错，
     * 于是**刚发了通知的那一行**被说成「还没到 xx 的服药时间」。
     * 这个集合就是那道误判的兜底。
     */
    val remindedPlanIds: Set<Long> = emptySet(),
    /**
     * 本地库里**有没有计划**（不管今天吃不吃）。
     *
     * ⚠️ 这是「没有计划」与「今天不是服药日」的分界：
     * 前者要引导老人去**建**一条，后者要告诉他「今天不用吃、下次是几号」。
     * 混成一句「今日暂无计划」= 替老人断言了一件没确定的事。
     */
    val hasPlans: Boolean = false,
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
    /**
     * 闹钟状态表：每个计划排到什么时候、今天响过没有。
     *
     * 首页用它算出「今天已经响过提醒」的那些计划（见 [HomeData.remindedPlanIds]），
     * 让那一行**无视时钟一律进得去**。
     */
    alarmState: Flow<Map<Long, AlarmStateEntry>> = flowOf(emptyMap()),
    /**
     * **定期重算的触发器**（见 [ticks]）。
     *
     * ⚠️ **这是个测试缝**：JVM 单测里 `runTest` 会推进**虚拟时间**，
     * 一个无限循环的 ticker 会让测试永远跑不完（`runTest` 等的是「没有待办任务了」）。
     * 单测里传 `flowOf(0L)`——只发一次，等于「不敲」。
     */
    ticks: Flow<Long> = defaultTicks(),
) : ViewModel() {

    /**
     * 触发重新计算（**手动**敲的那一下）。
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

    /**
     * 「现在几点」变了就重新算一遍。
     *
     * 两条来源合成一条：
     * - [tick]：手动敲（回到前台）；
     * - [ticks]：**定期自己敲**——系统时间会被拨动（NTP 校时、用户改时间、
     *   换时区），而列表里的「今天」是算列表那一刻的时钟。
     *   时钟一变，列表不跟着变 → 那一行的时刻判定就跟着错
     *   （「刚发了通知却点不进去」就是从这儿来的）。
     */
    private val clock: Flow<Long> = merge(tick, ticks)

    val state: StateFlow<UiState<HomeData>> =
        reload
            .flatMapLatest {
                // 异常要在**每一条分支上**变成值（asResult）：
                // 放在 combine 外面的话，上游一失败整条流就终止，
                // 错误态永远传不到界面，`reload` 再怎么加也传不下去。
                combine(
                    plans.asResult(),
                    records.asResult(),
                    alarmState.asResult(),
                    clock,
                ) { planResult, recordResult, alarmResult, _ ->
                    Triple(planResult, recordResult, alarmResult)
                }
            }
            .map { (planResult, recordResult, alarmResult) ->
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
                    // ⚠️ **建一次索引，这一轮所有查找都用它**：
                    // 原来 `nextDose` / `todayEntries` / 卡片的时刻各扫一遍全量记录，
                    // 每条计划还要再扫一遍（statusOf + DoseTiming）——
                    // 10 条计划 × 1000 条记录就是几万次扫描。
                    val index = DoseRecordIndex(recordList)
                    val todayNext = TodayPlanner.nextDose(planList, index, now)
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
                            entries = TodayPlanner.todayEntries(planList, index, now),
                            nextDoseDate = todayNext?.let { today } ?: futureNext?.second,
                            nextDosePlan = todayNext ?: futureNext?.first,
                            // 卡片显示的那一顿**现在是几点**：
                            // 老人点了「10 分钟后提醒」之后，这里给的是 08:10 而不是 08:00。
                            nextTiming = when {
                                todayNext != null -> DoseTiming.of(todayNext, index, today)
                                futureNext != null ->
                                    DoseTiming.of(futureNext.first, index, futureNext.second)
                                else -> null
                            },
                            // 「今天已经响过提醒」的那些计划 → 那一行无视时钟一律进得去。
                            // 读不到闹钟状态不算失败（那只影响这一条兜底），
                            // 但也不能因此让整个首页变成错误页。
                            remindedPlanIds = alarmResult
                                .getOrNull()
                                .orEmpty()
                                .filterValues { it.handledDate == TodayPlanner.today(now) }
                                .keys,
                            // 「一条计划都没有」与「今天不是服药日」是**两件事**：
                            // 前者要给建计划的入口，后者要给「下次是几号」。
                            hasPlans = planList.isNotEmpty(),
                        ),
                    )
                }
            }
            // ⚠️ **重算放到后台线程**。
            //
            // `stateIn(viewModelScope)` 的 `viewModelScope` 是 Main.immediate，
            // 所以 `map` 里的计算**跑在主线程**——而它是每 30 秒一次的重算
            // （`CLOCK_TICK_MILLIS`）：挑下一顿 + 算今日列表 + 算每条的状态。
            // 记录多的时候那是一笔实打实的主线程耗时，老人正好在这时候滚动或切页面。
            //
            // `flowOn` 放在 `stateIn` **之前**：它换的是上游的计算线程，
            // 收集（`stateIn`）仍在主线程——界面拿到的还是不可变的数据类。
            .flowOn(Dispatchers.Default)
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

    companion object {
        /**
         * 列表重新计算的周期（毫秒）。
         *
         * 30 秒：不密到浪费电，又密到「时间被拨动后一分钟内就能看到新的今天」。
         *
         * ⚠️ **只重算，不重读本地库** —— 本地数据没变，变的是「现在几点」。
         */
        const val CLOCK_TICK_MILLIS = 30_000L

        /**
         * 默认的**周期时钟源**：每 [CLOCK_TICK_MILLIS] 毫秒发一次。
         *
         * ⚠️ **这是个冷流**（每次订阅各敲各的）。首页只订阅一次
         * （`stateIn` 的上游只有一条），所以实际只有一个在跑。
         *
         * ⚠️ **JVM 单测里绝不能直接用它**：`runTest` 推进的是**虚拟时间**，
         * 一个无限循环的 ticker 会让测试永远跑不完（`runTest` 等的是
         * 「没有待办任务了」，而这个 ticker 永远还有下一个）。
         * 单测要传 `flowOf(0L)` —— 只发一次，等于「不敲」。
         */
        fun defaultTicks(): Flow<Long> = flow {
            while (true) {
                emit(System.currentTimeMillis())
                delay(CLOCK_TICK_MILLIS)
            }
        }
    }
}
