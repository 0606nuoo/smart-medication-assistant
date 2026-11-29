package com.smartmedication.assistant.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartmedication.assistant.SmaApplication
import com.smartmedication.assistant.domain.model.RepeatRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 服药提醒的闹钟接收器。
 *
 * 收到广播 → 发通知 → 把这个计划挪到**下一个服药日**再排一次
 * （计划重复，所以响完要续上；今天这一顿标记为已处理，不再打扰）。
 *
 * ⚠️ **闹钟链路里没有网络**：重复规则只能从 intent extras 里拿
 * （见 [AlarmContracts.EXTRA_REPEAT_KEY]）。解不出来就**不重排**——
 * 回退成「每天」会给**非服药日**排上闹钟。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val planLocalId = intent.getLongExtra(AlarmContracts.EXTRA_PLAN_LOCAL_ID, -1L)
        if (planLocalId < 0L) return

        val title = intent.getStringExtra(AlarmContracts.EXTRA_PLAN_TITLE).orEmpty()
        val time = intent.getStringExtra(AlarmContracts.EXTRA_PLAN_TIME).orEmpty()
        val medicines = intent.getStringArrayExtra(AlarmContracts.EXTRA_PLAN_MEDICINES)
            ?.toList()
            .orEmpty()
        val isSnooze = intent.action == ReminderScheduler.ACTION_SNOOZE
        // 重复规则指纹。解不出来（升级前排的闹钟）时是 null。
        val repeat = RepeatRule.decode(intent.getStringExtra(AlarmContracts.EXTRA_REPEAT_KEY))

        NotificationHelper.showReminder(
            context = context,
            planLocalId = planLocalId,
            title = title,
            time = time,
            medicines = medicines,
            isSnooze = isSnooze,
        )

        if (isSnooze) return

        // ⚠️ **解不出重复规则就不重排**：既不按「每天」排，也不撤掉现有的。
        // 回退成「每天」→ `markHandledToday` 按每天续排 → 给非服药日排上闹钟。
        // 这种情况只出现在「升级前排的闹钟、升级后还没重排过」的窗口里，
        // 下一次重排会把它换成带规则的新闹钟。
        if (repeat == null) return

        // 每日提醒：今天这一顿算处理过了，把闹钟挪到下一个服药日。
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // 调度器从容器里拿（一个存储一个主人）。
                val container = (appContext as? SmaApplication)?.container
                container?.reminderScheduler?.markHandledToday(
                    PlanSnapshot(
                        localId = planLocalId,
                        title = title,
                        time = time,
                        medicines = medicines,
                        repeat = repeat,
                    )
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
