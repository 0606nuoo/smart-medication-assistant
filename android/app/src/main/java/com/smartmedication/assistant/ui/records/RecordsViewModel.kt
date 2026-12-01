package com.smartmedication.assistant.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.repo.RecordsSource
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * 服药记录的 ViewModel。
 *
 * 数据来自**本地库**：断网也能看历史。
 *
 * **首帧仍然是 `Loading`**：本地库还没读出来的时候不能显示「暂无记录」——
 * 「没取到」不等于「确实没有」。本地库永远有数据，所以真正的"失败"不存在，
 * 但"还没读到"和"确实没有"必须分得开。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordsViewModel(repository: RecordsSource) : ViewModel() {

    /**
     * 重新读本地库的触发器。
     *
     * 本地库是 DataStore 的流，读失败极少（坏 JSON 已经降级成空库）。
     * 但真失败时不能给一颗**点了没反应**的「重试」——重新读一次是真能做的事，
     * 就得真的重新读。
     */
    private val reload = MutableStateFlow(0)

    val state: StateFlow<UiState<List<RecordsGroup>>> = reload
        .flatMapLatest {
            // catch 放在 flatMapLatest **里面**：放在外面的话，上游一失败
            // 整个流就结束了，reload 再怎么加也传不下去。
            repository.records()
                .map<List<LocalDoseRecord>, UiState<List<RecordsGroup>>> { records ->
                    UiState.Ready(groupByDate(records))
                }
                .catch { throwable ->
                    // ⚠️ **固定的中文文案**：异常原文可能是本地库 JSON 的一角
                    // （那是**健康数据**：吃了什么药）。写日志也一样不行——
                    // 排查用得上的是**异常类型**，不是消息本身。
                    //
                    // `android.util.Log` 在 JVM 单测里会抛"未 mock"，
                    // 所以包一层——日志失败不该把读盘失败也带崩。
                    runCatching {
                        android.util.Log.w(
                            "RecordsViewModel",
                            "读取服药记录失败：${throwable::class.java.simpleName}",
                        )
                    }
                    emit(UiState.Error("读取服药记录失败"))
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UiState.Loading,
        )

    /** 重新读一次本地库。 */
    fun retry() {
        reload.value = reload.value + 1
    }
}

/**
 * 按日期分组，组内按时刻折叠。
 *
 * 日期**新的在前**（老人最关心的是今天和昨天）。
 */
private fun groupByDate(
    records: List<LocalDoseRecord>,
): List<RecordsGroup> = records
    .groupBy { it.date }
    .toList()
    .sortedByDescending { (date, _) -> date }
    .map { (date, dayRecords) ->
        RecordsGroup(
            date = date,
            records = dayRecords
                .map {
                    DoseRecord(
                        time = it.time,
                        title = it.titleSnapshot,
                        status = it.status,
                        verified = it.verified,
                    )
                }
                .foldByTime(),
        )
    }

/**
 * 把同一天同一时刻**同一个计划**的多条记录折叠成一条。
 *
 * snooze 之后再 confirm，后端会留下两条同日记录（一条 pending、一条 completed）。
 * 原样显示就是"08:00 待完成"和"08:00 已完成"两行，老人会以为要吃两次。
 * 折叠后取状态最好的那条。
 *
 * 折叠键是 **(时刻, 计划名)** 而不是只有时刻：两条计划都在 08:00 吃药时，
 * 只按时刻折叠会把其中一条**吃掉**——老人会以为今天只吃一种药。
 */
internal fun List<DoseRecord>.foldByTime(): List<DoseRecord> =
    groupBy { it.time to it.title }
        .map { (_, records) ->
            val best = records.maxBy { it.status.displayPriority }
            // 折叠进来的**已确认**记录里只要有一条没核对过，折叠结果就算没核对过——
            // 宁可提醒，不要漏。
            //
            // 只看**已确认**的：`pending`（snooze 产生的待完成）本来就没核对过，
            // 但那不是「漏核对」，是「还没吃」——别混为一谈。
            val confirmed = records.filter { it.status.isCompleted }
            best.copy(verified = confirmed.isEmpty() || confirmed.all { it.verified })
        }
        .sortedBy { it.time }

/** 同一条记录有多条时，哪条的状态最"好"（最该展示给用户）。 */
private val DoseStatus.displayPriority: Int
    get() = when (this) {
        DoseStatus.COMPLETED -> 3
        DoseStatus.DELAYED -> 2
        DoseStatus.PENDING -> 1
        DoseStatus.UNCONFIRMED -> 0
    }
