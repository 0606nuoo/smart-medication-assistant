package com.smartmedication.assistant.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.smartmedication.assistant.domain.TimeFormat
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 服药提醒的闹钟调度。
 *
 * 闹钟是**后端数据的本地投影**：计划在什么时候、提醒什么，都由后端说了算。
 * 所以每次计划变动（新建/修改/删除/开机/回到前台）都要重新排一遍，
 * 否则会出现"改了时间还按老时间响"或"删了计划还在响"。
 *
 * 精确闹钟在 Android 12+ 需要用户授予；拿不到权限时降级为不精确闹钟，
 * 并在设置页明确告诉用户"提醒可能会晚一会儿"。
 */
class ReminderScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val alarmManager: AlarmManager =
        appContext.getSystemService(AlarmManager::class.java)

    /** 是否拿到了精确闹钟权限（Android 12+）。 */
    fun canScheduleExactAlarms(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

    /**
     * 按计划重排全部闹钟。
     *
     * 每个计划一个闹钟，请求码用 planId，天然互不干扰。
     */
    fun rescheduleAll(plans: List<PlanSnapshot>) {
        plans.forEach { plan ->
            scheduleDaily(plan)
        }
    }

    /** 排某个计划的每日提醒。 */
    fun scheduleDaily(plan: PlanSnapshot) {
        val triggerAt = nextOccurrenceMillis(plan.time)
        val pendingIntent = dailyPendingIntent(plan)
        if (canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent,
            )
        } else {
            // 没有精确闹钟权限时的降级：系统会在一个时间窗内择机触发。
            alarmManager.setWindow(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                INEXACT_WINDOW_MILLIS,
                pendingIntent,
            )
        }
    }

    /** 排一次性的"稍后提醒"。 */
    fun scheduleSnooze(plan: PlanSnapshot, triggerAtMillis: Long) {
        val pendingIntent = snoozePendingIntent(plan)
        if (canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent,
            )
        } else {
            alarmManager.setWindow(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                INEXACT_WINDOW_MILLIS,
                pendingIntent,
            )
        }
    }

    /** 取消某个计划的每日提醒。 */
    fun cancelDaily(planId: Int) {
        alarmManager.cancel(dailyPendingIntent(planId))
    }

    /** 取消某个计划的稍后提醒。 */
    fun cancelSnooze(planId: Int) {
        alarmManager.cancel(snoozePendingIntent(planId))
    }

    // PendingIntent 的身份只由 requestCode + action 决定，extras 不参与比较，
    // 所以取消时不必再带上计划内容。

    private fun dailyPendingIntent(plan: PlanSnapshot): PendingIntent =
        dailyPendingIntent(plan.id, plan.title, plan.time, plan.medicines)

    private fun dailyPendingIntent(
        planId: Int,
        title: String = "",
        time: String = "",
        medicines: List<String> = emptyList(),
    ): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_DAILY
            putExtra(AlarmContracts.EXTRA_PLAN_ID, planId)
            putExtra(AlarmContracts.EXTRA_PLAN_TITLE, title)
            putExtra(AlarmContracts.EXTRA_PLAN_TIME, time)
            putExtra(AlarmContracts.EXTRA_PLAN_MEDICINES, medicines.toTypedArray())
        }
        return PendingIntent.getBroadcast(
            appContext,
            planId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun snoozePendingIntent(plan: PlanSnapshot): PendingIntent =
        snoozePendingIntent(plan.id, plan.title, plan.time, plan.medicines)

    private fun snoozePendingIntent(
        planId: Int,
        title: String = "",
        time: String = "",
        medicines: List<String> = emptyList(),
    ): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(AlarmContracts.EXTRA_PLAN_ID, planId)
            putExtra(AlarmContracts.EXTRA_PLAN_TITLE, title)
            putExtra(AlarmContracts.EXTRA_PLAN_TIME, time)
            putExtra(AlarmContracts.EXTRA_PLAN_MEDICINES, medicines.toTypedArray())
        }
        // 请求码 +1，与每日提醒分开：稍后提醒和每日提醒可以同时存在。
        return PendingIntent.getBroadcast(
            appContext,
            planId + SNOOZE_REQUEST_CODE_OFFSET,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_DAILY = "com.smartmedication.assistant.action.DAILY_REMINDER"
        const val ACTION_SNOOZE = "com.smartmedication.assistant.action.SNOOZE_REMINDER"

        /** 稍后提醒的请求码偏移，与每日提醒错开。 */
        const val SNOOZE_REQUEST_CODE_OFFSET = 100_000

        /** 降级闹钟的时间窗：15 分钟内择机触发。 */
        private const val INEXACT_WINDOW_MILLIS = 15 * 60 * 1000L

        /**
         * 下一次触发时刻：今天该时间点还没过就用今天的，否则用明天的。
         *
         * 时间必须补零——`"9:00"` 这种写法会让后端挑错下一顿。
         */
        fun nextOccurrenceMillis(hhmm: String): Long =
            nextOccurrenceMillis(hhmm, LocalDateTime.now())

        /**
         * 下一次触发时刻：今天该时间点还没过就用今天的，否则用明天的。
         *
         * 把"现在"作为参数传进来，是为了能写确定性的测试——
         * 这个函数决定闹钟什么时候响，不能靠真实时钟来验。
         */
        fun nextOccurrenceMillis(hhmm: String, now: LocalDateTime): Long {
            val normalized = TimeFormat.normalize(hhmm)
            var target = if (normalized == null) {
                now.plusMinutes(1)
            } else {
                val time = java.time.LocalTime.parse(normalized)
                now.toLocalDate().atTime(time)
            }
            if (!target.isAfter(now)) {
                target = target.plusDays(1)
            }
            return target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
    }
}

/**
 * 排闹钟时带上的计划快照。
 *
 * 快照跟着 PendingIntent 走，闹钟响的时候不必再问后端——
 * 到点那一刻网络可能正好不通，而"没收到提醒"是最不能接受的失败。
 */
data class PlanSnapshot(
    val id: Int,
    val title: String,
    val time: String,
    val medicines: List<String>,
)
