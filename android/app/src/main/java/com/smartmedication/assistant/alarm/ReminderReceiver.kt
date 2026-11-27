package com.smartmedication.assistant.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartmedication.assistant.SmaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 服药提醒的闹钟接收器。
 *
 * 收到广播 → 发通知 → 把这个计划**明天**同一时刻再排一次
 * （计划每天重复，所以响完要续上；今天这一顿标记为已处理，不再打扰）。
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

        NotificationHelper.showReminder(
            context = context,
            planLocalId = planLocalId,
            title = title,
            time = time,
            medicines = medicines,
            isSnooze = isSnooze,
        )

        if (isSnooze) return

        // 每日提醒：今天这一顿算处理过了，把闹钟挪到明天。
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
                    )
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
