package com.smartmedication.assistant.ui.reminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.alarm.PlanSnapshot
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.data.repo.RecordRepository
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 服药提醒页的状态。
 *
 * 按钮动作的结果单独一条流，和"计划内容"分开：内容加载失败与"已服用"保存失败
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
 * 计划内容来自**本地库**（断网也要能点"已服用"），
 * 确认与稍后提醒**先写本地**，联网后由同步引擎补传给后端。
 */
class ReminderViewModel(
    private val planRepository: PlanRepository,
    private val recordRepository: RecordRepository,
    private val scheduler: ReminderScheduler,
    private val store: SettingsStore,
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

    init {
        viewModelScope.launch {
            _snoozeMinutes.value = store.snoozeMinutes()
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
            _plan.value = UiState.Ready(plan)
        }
    }

    /** 重试：重新读当前计划。 */
    fun retry() = load(currentPlanLocalId)

    /**
     * 已服用。
     *
     * **先落本地**：界面立刻变成"已完成"，断网也不影响。
     * 同时把本地状态收干净：撤掉稍后提醒的闹钟，今天这一顿标记为已处理
     * （每日闹钟挪到明天）——否则会提醒一个用户刚吃过的药。
     */
    fun confirm() = runAction {
        val plan = currentPlan ?: error("还没有加载到计划")
        recordRepository.confirm(plan)
        scheduler.cancelSnooze(plan.localId)
        scheduler.markHandledToday(plan.toSnapshot())
        "已确认服药"
    }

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
            plan.toSnapshot(),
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

    private fun LocalPlan.toSnapshot(): PlanSnapshot = PlanSnapshot(
        localId = localId,
        title = title,
        time = time,
        medicines = medicines.map { "${it.name} × ${it.count}" },
    )

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 10
    }
}
