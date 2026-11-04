package com.smartmedication.assistant.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartmedication.assistant.data.prefs.SettingsStore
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
        val planId = intent.getIntExtra(AlarmContracts.EXTRA_PLAN_ID, -1)
        if (planId < 0) return

        val title = intent.getStringExtra(AlarmContracts.EXTRA_PLAN_TITLE).orEmpty()
        val time = intent.getStringExtra(AlarmContracts.EXTRA_PLAN_TIME).orEmpty()
        val medicines = intent.getStringArrayExtra(AlarmContracts.EXTRA_PLAN_MEDICINES)
            ?.toList()
            .orEmpty()
        val isSnooze = intent.action == ReminderScheduler.ACTION_SNOOZE

        NotificationHelper.showReminder(
            context = context,
            planId = planId,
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
                ReminderScheduler(appContext, SettingsStore(appContext)).markHandledToday(
                    PlanSnapshot(
                        id = planId,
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
