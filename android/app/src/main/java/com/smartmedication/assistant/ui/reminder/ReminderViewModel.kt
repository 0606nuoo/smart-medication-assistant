package com.smartmedication.assistant.ui.reminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.alarm.PlanSnapshot
import com.smartmedication.assistant.alarm.ReminderScheduler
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
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
) : ViewModel() {

    /** 当前提醒的计划 id。放在最前面声明：下面的 lambda 会在加载时才读它。 */
    private var currentPlanId: Int = 0

    private val controller = LoadController<PlanDetail>(viewModelScope) {
        planRepository.loadPlan(currentPlanId)
    }

    val plan: StateFlow<UiState<PlanDetail>> = controller.state

    /** 当前计划详情，snooze 排闹钟时用来带药名。 */
    private var currentPlan: PlanDetail? = null

    private val _action = MutableStateFlow<ActionState>(ActionState.Idle)
    val action: StateFlow<ActionState> = _action.asStateFlow()

    fun load(planId: Int) {
        currentPlanId = planId
        controller.load()
    }

    init {
        viewModelScope.launch {
            controller.state.collect { state ->
                if (state is UiState.Ready) currentPlan = state.data
            }
        }
    }

    /** 重试：重新拉当前计划的详情。 */
    fun retry() = controller.load()

    /** 已服用。重复确认时展示后端返回的既有结果，不覆盖、不新增。 */
    fun confirm() = runAction {
        val result = recordRepository.confirm(currentPlanId)
        "已确认服药（${result.status.label}）"
    }

    /** 稍后提醒。已确认过时后端会返回业务失败，原样透出。 */
    fun snooze(delayMinutes: Int = 10) = runAction {
        val result = recordRepository.snooze(currentPlanId, delayMinutes)
        // 后端给了下次提醒时刻，本地按它排一个一次性闹钟。
        scheduleSnoozeAlarm(result.nextReminderTime)
        "将在 $delayMinutes 分钟后再次提醒"
    }

    /** 把后端返回的「yyyy-MM-dd HH:mm:ss」换算成毫秒时间戳。 */
    private fun parseServerTime(value: String): Long? = runCatching {
        LocalDateTime.parse(value, SERVER_TIME_FORMAT)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    }.getOrNull()

    private fun scheduleSnoozeAlarm(nextReminderTime: String) {
        val triggerAt = parseServerTime(nextReminderTime) ?: return
        val plan = currentPlan
        scheduler.scheduleSnooze(
            PlanSnapshot(
                id = currentPlanId,
                title = plan?.title.orEmpty(),
                time = plan?.time.orEmpty(),
                medicines = plan?.medicines?.map { "${it.name} × ${it.count}" }.orEmpty(),
            ),
            triggerAt,
        )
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

    companion object {
        private val SERVER_TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }

    /** 动作结果播报完毕后复位，避免旋转屏幕后重复弹 SnackBar。 */
    fun consumeAction() {
        _action.value = ActionState.Idle
    }
}
