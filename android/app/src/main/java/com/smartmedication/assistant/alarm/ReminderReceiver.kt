package com.smartmedication.assistant.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 服药提醒的闹钟接收器。
 *
 * 收到广播 → 发通知 → 把这个计划的**明天**同一时刻再排一次
 * （计划每天重复，所以响完要续上）。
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

        NotificationHelper.showReminder(context, planId, title, time, medicines)

        if (intent.action == ReminderScheduler.ACTION_DAILY) {
            // 每日提醒响完，续上明天的同一时刻。
            ReminderScheduler(context).scheduleDaily(
                PlanSnapshot(
                    id = planId,
                    title = title,
                    time = time,
                    medicines = medicines,
                )
            )
        }
    }
}
