package com.smartmedication.assistant.ui.reminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.alarm.PlanSnapshot
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.data.repo.RecordRepository
import com.smartmedication.assistant.domain.model.PlanDetail
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.state.LoadController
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

class ReminderViewModel(
    private val planRepository: PlanRepository,
    private val recordRepository: RecordRepository,
    private val scheduler: ReminderScheduler,
    private val store: SettingsStore,
) : ViewModel() {

    /** 当前提醒的计划 id。放在最前面声明：下面的 lambda 会在加载时才读它。 */
    private var currentPlanId: Int = 0

    /** 当前计划详情，snooze 排闹钟时用来带药名。 */
    private var currentPlan: PlanDetail? = null

    private val controller = LoadController<PlanDetail>(viewModelScope) {
        planRepository.loadPlan(currentPlanId)
    }

    val plan: StateFlow<UiState<PlanDetail>> = controller.state

    private val _action = MutableStateFlow<ActionState>(ActionState.Idle)
    val action: StateFlow<ActionState> = _action.asStateFlow()

    /** 稍后提醒的分钟数（用户在设置里可改）。 */
    private val _snoozeMinutes = MutableStateFlow(DEFAULT_SNOOZE_MINUTES)
    val snoozeMinutes: StateFlow<Int> = _snoozeMinutes.asStateFlow()

    init {
        viewModelScope.launch {
            controller.state.collect { state ->
                if (state is UiState.Ready) currentPlan = state.data
            }
        }
        viewModelScope.launch {
            _snoozeMinutes.value = store.snoozeMinutes()
        }
    }

    fun load(planId: Int) {
        currentPlanId = planId
        controller.load()
    }

    /** 重试：重新拉当前计划的详情。 */
    fun retry() = controller.load()

    /**
     * 已服用。
     *
     * 重复确认时展示后端返回的既有结果，不覆盖、不新增。
     * 同时把本地状态收干净：撤掉稍后提醒的闹钟，今天这一顿标记为已处理
     * （每日闹钟挪到明天）——否则会提醒一个用户刚吃过的药。
     */
    fun confirm() = runAction {
        val result = recordRepository.confirm(currentPlanId)
        scheduler.cancelSnooze(currentPlanId)
        currentPlan?.let { scheduler.markHandledToday(it.toSnapshot()) }
        "已确认服药（${result.status.label}）"
    }

    /**
     * 稍后提醒。已确认过时后端会返回业务失败，原样透出。
     */
    fun snooze() = runAction {
        val minutes = _snoozeMinutes.value
        recordRepository.snooze(currentPlanId, minutes)
        // 排闹钟用**本机时钟**：后端返回的 next_reminder_time 是服务端本地时间的
        // 裸字符串，按本机时区解释会差一个时区（后端 UTC + 手机 CST → 差 8 小时）。
        // 延迟是相对量，"本机 now + 延迟"最稳。
        currentPlan?.let { plan ->
            scheduler.scheduleSnooze(
                plan.toSnapshot(),
                System.currentTimeMillis() + minutes * 60_000L,
            )
        }
        "将在 $minutes 分钟后再次提醒"
    }

    private fun runAction(block: suspend () -> String) {
        if (_action.value == ActionState.Working) return
        _action.value = ActionState.Working
        viewModelScope.launch {
            _action.value = try {
                ActionState.Done(block())
            } catch (e: ApiException) {
                ActionState.Failed(e.message)
            }
        }
    }

    /** 动作结果播报完毕后复位，避免旋转屏幕后重复弹 SnackBar。 */
    fun consumeAction() {
        _action.value = ActionState.Idle
    }

    private fun PlanDetail.toSnapshot(): PlanSnapshot = PlanSnapshot(
        id = id,
        title = title,
        time = time,
        medicines = medicines.map { "${it.name} × ${it.count}" },
    )

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 10
    }
}
