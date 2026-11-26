package com.smartmedication.assistant.ui.reminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.data.repo.RecordRepository
import com.smartmedication.assistant.data.repo.toAlarmSnapshot
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.TodayPlanner
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * 服药提醒页的状态。
 *
 * 按钮动作的结果单独一条流，和"计划内容"分开：内容加载失败与"稍后提醒"保存失败
 * 是两回事，不能共用一个错误位。
 */
sealed interface ActionState {
    data object Idle : ActionState
    data object Working : ActionState
    data class Done(val message: String) : ActionState
    data class Failed(val message: String) : ActionState
}

/**
 * 服药提醒页的 ViewModel。
 *
 * 计划内容来自**本地库**（断网也能看）。
 *
 * ⚠️ **这一页没有「直接标记已服用」**：
 * 「拍照核对并确认服用」是**唯一**能记录已服用的入口——
 * 核对在核对页做，写记录也在那里做（见 [com.smartmedication.assistant.ui.verify.VerifyImageViewModel]）。
 * 留在这一页的只有「稍后提醒」。
 */
class ReminderViewModel(
    private val planRepository: PlanRepository,
    private val recordRepository: RecordRepository,
    private val scheduler: ReminderScheduler,
    private val store: SettingsStore,
    /** 本地库里的服药记录：算这条计划今天的状态用。 */
    records: Flow<List<LocalDoseRecord>>,
) : ViewModel() {

    /** 当前提醒的**本地**计划 id。 */
    private var currentPlanLocalId: Long = 0L

    /** 当前计划，snooze 排闹钟时用来带药名。 */
    private var currentPlan: LocalPlan? = null

    private val _plan = MutableStateFlow<UiState<LocalPlan>>(UiState.Loading)
    val plan: StateFlow<UiState<LocalPlan>> = _plan.asStateFlow()

    private val _action = MutableStateFlow<ActionState>(ActionState.Idle)
    val action: StateFlow<ActionState> = _action.asStateFlow()

    /** 稍后提醒的分钟数（用户在设置里可改）。 */
    private val _snoozeMinutes = MutableStateFlow(DEFAULT_SNOOZE_MINUTES)
    val snoozeMinutes: StateFlow<Int> = _snoozeMinutes.asStateFlow()

    /** 当前计划（给状态计算用）。 */
    private val _current = MutableStateFlow<LocalPlan?>(null)

    /** 本地库里的记录。 */
    private val _records = MutableStateFlow<List<LocalDoseRecord>>(emptyList())

    /**
     * 这条计划今天的状态。
     *
     * 核对页完成后退回提醒页时，靠它显示「已完成」——
     * 不刷新的话还挂着「待完成」，那是在骗老人。
     */
    val status: StateFlow<DoseStatus> = combine(_current, _records) { plan, records ->
        if (plan == null) {
            DoseStatus.PENDING
        } else {
            TodayPlanner.statusOf(plan, records, TodayPlanner.today(LocalDateTime.now()))
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DoseStatus.PENDING,
    )

    init {
        viewModelScope.launch {
            _snoozeMinutes.value = store.snoozeMinutes()
        }
        viewModelScope.launch {
            records.collect { _records.value = it }
        }
    }

    fun load(planLocalId: Long) {
        currentPlanLocalId = planLocalId
        _plan.value = UiState.Loading
        viewModelScope.launch {
            val plan = planRepository.plan(planLocalId)
            if (plan == null) {
                _plan.value = UiState.Error("找不到这条服药计划")
                return@launch
            }
            currentPlan = plan
            _current.value = plan
            _plan.value = UiState.Ready(plan)
        }
    }

    /**
     * 重新读一次计划（**回到前台**时调）。
     *
     * 核对页完成后退回提醒页：这一顿已经「已完成」了，
     * 不刷新的话还挂着「待完成」——那是**假终态**。
     *
     * **不闪「加载中」**：内容还在，只是状态变了。
     */
    fun refresh() {
        viewModelScope.launch {
            val plan = planRepository.plan(currentPlanLocalId) ?: return@launch
            currentPlan = plan
            _current.value = plan
            _plan.value = UiState.Ready(plan)
        }
    }

    /** 重试：重新读当前计划。 */
    fun retry() = load(currentPlanLocalId)

    /**
     * 稍后提醒。
     *
     * 状态保持"待完成"（"稍后提醒"不是"延迟完成"），
     * 闹钟按**本机时钟**排：`now + 延迟`。
     */
    fun snooze() = runAction {
        val plan = currentPlan ?: error("还没有加载到计划")
        val minutes = _snoozeMinutes.value
        recordRepository.snooze(plan, minutes)
        // 排闹钟用**本机时钟**：后端返回的 next_reminder_time 是服务端本地时间的
        // 裸字符串，按本机时区解释会差一个时区（后端 UTC + 手机 CST → 差 8 小时）。
        // 延迟是相对量，"本机 now + 延迟"最稳。
        scheduler.scheduleSnooze(
            plan.toAlarmSnapshot(),
            System.currentTimeMillis() + minutes * 60_000L,
        )
        "将在 $minutes 分钟后再次提醒"
    }

    private fun runAction(block: suspend () -> String) {
        if (_action.value == ActionState.Working) return
        _action.value = ActionState.Working
        viewModelScope.launch {
            _action.value = try {
                ActionState.Done(block())
            } catch (e: Exception) {
                ActionState.Failed(e.message ?: "操作失败，请稍后重试")
            }
        }
    }

    /** 动作结果播报完毕后复位，避免旋转屏幕后重复弹 SnackBar。 */
    fun consumeAction() {
        _action.value = ActionState.Idle
    }

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 10
    }
}
