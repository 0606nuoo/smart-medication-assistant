package com.smartmedication.assistant.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.smartmedication.assistant.data.prefs.AlarmStateEntry
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.domain.TimeFormat
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 服药提醒的闹钟调度。
 *
 * 闹钟是**本地计划库的本地投影**：计划在什么时候、提醒什么，由本机库说了算。
 * 所以每次计划变动（新建/修改/删除/开机/进程启动）都要重新排一遍，
 * 否则会出现"改了时间还按老时间响"或"删了计划还在响"。
 *
 * 排程不能只看"现在几点"，还得知道"这个计划今天响过没有、排到什么时候"——
 * 那些记在 [SettingsStore] 的闹钟状态里（见 [AlarmStateEntry]）。
 *
 * 精确闹钟在 Android 12+ 需要用户授予；拿不到权限时降级为不精确闹钟，
 * 并在设置页明确告诉用户"提醒可能会晚一会儿"。
 */
class ReminderScheduler(
    context: Context,
    private val store: SettingsStore,
) {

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
     * 三件事：取消**已经消失**的计划的闹钟、按规则排剩下的、记下状态。
     *
     * 注意这里**每个计划都会重新 set 一次**，哪怕本地状态说"已经排好了"——
     * 原因见 [resolveTrigger] 的注释。
     */
    suspend fun rescheduleAll(plans: List<PlanSnapshot>) {
        val state = store.alarmState().toMutableMap()
        val now = LocalDateTime.now()
        val nowMillis = System.currentTimeMillis()

        if (!store.remindersEnabled()) {
            // 用户关了提醒：把已知的闹钟都撤掉。
            state.keys.forEach {
                cancelDaily(it)
                cancelSnooze(it)
            }
            state.clear()
            store.saveAlarmState(state)
            return
        }

        // 1) 取消已经消失的计划——删掉的计划不该再响。
        val currentIds = plans.map { it.localId }.toSet()
        state.keys.filter { it !in currentIds }.forEach {
            cancelDaily(it)
            cancelSnooze(it)
            state.remove(it)
        }

        // 2) 逐个排。
        for (plan in plans) {
            val entry = state[plan.localId]
            val candidate = computeNextTrigger(plan.time, entry?.handledDate, now)
            if (candidate == null) {
                // 时间不合法（排不了）：把可能残留的闹钟撤掉，别让它照响。
                cancelDaily(plan.localId)
                cancelSnooze(plan.localId)
                state.remove(plan.localId)
                continue
            }

            // 每次都重新 set——时刻由 resolveTrigger 决定，保证**不往后推**。
            val triggerAt = resolveTrigger(
                entry = entry,
                planTime = plan.time,
                candidate = candidate,
                nowMillis = nowMillis,
                handledToday = entry?.handledDate == now.toLocalDate().toString(),
            )
            setAlarm(plan, triggerAt)
            state[plan.localId] = AlarmStateEntry(
                scheduledTime = plan.time,
                nextTriggerAt = triggerAt,
                handledDate = entry?.handledDate,
            )
        }

        store.saveAlarmState(state)
    }

    /**
     * 标记"今天这一顿已经处理了"（响过铃，或用户已确认）。
     *
     * 随后把每日闹钟挪到明天——**今天不再打扰**，但明天的提醒要留着。
     */
    suspend fun markHandledToday(plan: PlanSnapshot) {
        val state = store.alarmState().toMutableMap()
        val now = LocalDateTime.now()
        val today = now.toLocalDate().toString()
        val candidate = computeNextTrigger(plan.time, today, now)

        cancelDaily(plan.localId)
        if (candidate != null) {
            setAlarm(plan, candidate)
        }
        state[plan.localId] = AlarmStateEntry(
            scheduledTime = plan.time,
            nextTriggerAt = candidate ?: state[plan.localId]?.nextTriggerAt ?: 0L,
            handledDate = today,
        )
        store.saveAlarmState(state)
    }

    /** 排一次性的"稍后提醒"。 */
    fun scheduleSnooze(plan: PlanSnapshot, triggerAtMillis: Long) {
        setSnoozeAlarm(plan, triggerAtMillis)
    }

    /** 取消某个计划的每日提醒。 */
    fun cancelDaily(planLocalId: Long) {
        alarmManager.cancel(dailyPendingIntent(planLocalId))
    }

    /** 取消某个计划的稍后提醒。 */
    fun cancelSnooze(planLocalId: Long) {
        alarmManager.cancel(snoozePendingIntent(planLocalId))
    }

    private fun setAlarm(plan: PlanSnapshot, triggerAt: Long) {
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

    private fun setSnoozeAlarm(plan: PlanSnapshot, triggerAt: Long) {
        val pendingIntent = snoozePendingIntent(plan)
        if (canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent,
            )
        } else {
            alarmManager.setWindow(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                INEXACT_WINDOW_MILLIS,
                pendingIntent,
            )
        }
    }

    // PendingIntent 的身份只由 requestCode + action 决定，extras 不参与比较，
    // 所以取消时不必再带上计划内容。

    private fun dailyPendingIntent(plan: PlanSnapshot): PendingIntent =
        dailyPendingIntent(plan.localId, plan.title, plan.time, plan.medicines)

    private fun dailyPendingIntent(
        planLocalId: Long,
        title: String = "",
        time: String = "",
        medicines: List<String> = emptyList(),
    ): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_DAILY
            putExtra(AlarmContracts.EXTRA_PLAN_LOCAL_ID, planLocalId)
            putExtra(AlarmContracts.EXTRA_PLAN_TITLE, title)
            putExtra(AlarmContracts.EXTRA_PLAN_TIME, time)
            putExtra(AlarmContracts.EXTRA_PLAN_MEDICINES, medicines.toTypedArray())
        }
        return PendingIntent.getBroadcast(
            appContext,
            dailyRequestCode(planLocalId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun snoozePendingIntent(plan: PlanSnapshot): PendingIntent =
        snoozePendingIntent(plan.localId, plan.title, plan.time, plan.medicines)

    private fun snoozePendingIntent(
        planLocalId: Long,
        title: String = "",
        time: String = "",
        medicines: List<String> = emptyList(),
    ): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(AlarmContracts.EXTRA_PLAN_LOCAL_ID, planLocalId)
            putExtra(AlarmContracts.EXTRA_PLAN_TITLE, title)
            putExtra(AlarmContracts.EXTRA_PLAN_TIME, time)
            putExtra(AlarmContracts.EXTRA_PLAN_MEDICINES, medicines.toTypedArray())
        }
        // 请求码与每日提醒**相同**：PendingIntent 的身份是
        // (requestCode, action, …)，action 不一样就是两个不同的 PendingIntent，
        // 所以稍后提醒与每日提醒可以同时存在。
        // 以前用 `planId + 100000` 错开是多余的——那还会造成跨计划的号码撞车
        // （plan 1 的稍后提醒码 100001 == plan 100001 的每日提醒码），
        // 只是靠 action 侥幸没出事。
        return PendingIntent.getBroadcast(
            appContext,
            snoozeRequestCode(planLocalId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_DAILY = "com.smartmedication.assistant.action.DAILY_REMINDER"
        const val ACTION_SNOOZE = "com.smartmedication.assistant.action.SNOOZE_REMINDER"

        /** 本地计划 id 的上限：请求码是 Int，超了就排不了。 */
        const val MAX_LOCAL_ID = 2_147_483_647L

        /**
         * 每日提醒的请求码 = 本地计划 id。
         *
         * **身份靠 intent 的 extras**（带真正的本地 id），请求码只是去重键。
         */
        fun dailyRequestCode(planLocalId: Long): Int {
            require(planLocalId in 1..MAX_LOCAL_ID) { "本地计划 id 越界：$planLocalId" }
            return planLocalId.toInt()
        }

        /**
         * 稍后提醒的请求码：与每日提醒**同码**，靠 intent 的 action 区分。
         */
        fun snoozeRequestCode(planLocalId: Long): Int = dailyRequestCode(planLocalId)

        /** 降级闹钟的时间窗：15 分钟内择机触发。 */
        private const val INEXACT_WINDOW_MILLIS = 15 * 60 * 1000L

        /**
         * 下一次触发时刻（epoch millis）。时间不合法时返回 null（排不了）。
         *
         * 规则与后端对齐：后端挑"下一顿"用的是 `row["time"] >= current_time`，
         * **当前这一分钟仍算今天**。所以在 08:00:30 打开 App 时，
         * 08:00 那一顿要排在本分钟内，而不是被推到明天——
         * 否则界面显示"下一次服药 08:00"，用户却永远等不到通知。
         */
        fun computeNextTrigger(
            planTime: String,
            handledDate: String?,
            now: LocalDateTime,
        ): Long? {
            val normalized = TimeFormat.normalize(planTime) ?: return null
            val time = LocalTime.parse(normalized)
            val today = now.toLocalDate()
            val todayAt = LocalDateTime.of(today, time)

            val target = when {
                // 今天这一顿已经处理过（响过或已确认）→ 明天
                handledDate == today.toString() -> todayAt.plusDays(1)
                // 还没到 → 今天
                todayAt.isAfter(now) -> todayAt
                // 落在当前这一分钟内 → 本分钟内（对齐后端的 >= 语义）
                now.isBefore(todayAt.plusMinutes(1)) -> now.withSecond(0).plusMinutes(1)
                // 已经过去 → 明天
                else -> todayAt.plusDays(1)
            }
            return target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }

        /**
         * 这次要把闹钟排到几点？
         *
         * 两个互相拉扯的约束在这里汇合：
         *
         * 1. **绝不把已有闹钟往后推。** 同一个 PendingIntent 重新 `set` 会改写触发时刻，
         *    等于主动取消今天还没触发的提醒。所以已排好的闹钟保持原时刻。
         * 2. **必须重新 set 一次。** 本地状态**不是**"系统里真的有这个闹钟"的证据：
         *    系统重启、用户强制停止应用、应用更新、用户在系统设置里清掉闹钟，
         *    都会清空系统的闹钟表，而本地状态原封不动。
         *    如果因为"状态说已经排好了"就跳过 `set`，这些场景下就一个闹钟都不会有——
         *    等于"重启手机后再也不提醒"。
         *
         * 所以：**每次都重新 set，但时刻取"已排时刻"与"新算时刻"里较早的那个。**
         * 重新 set 同一个时刻是无害的（幂等），而且能把丢失的闹钟补回来。
         */
        fun resolveTrigger(
            entry: AlarmStateEntry?,
            planTime: String,
            candidate: Long,
            nowMillis: Long,
            handledToday: Boolean,
        ): Long {
            if (entry == null) return candidate
            // 计划改了时间：按新时间排。
            if (entry.scheduledTime != planTime) return candidate
            // 今天这一顿已经处理过：只排明天，别把今天又响一遍。
            if (handledToday) return candidate
            val existing = entry.nextTriggerAt
            // 已排的已经过期（响过了 / 被系统清掉了）：按新算的排。
            if (existing <= nowMillis) return candidate
            // 已排的还在未来：保持它，不往后推；但如果新算的更早，往前挪。
            return if (existing < candidate) existing else candidate
        }
    }
}

/**
 * 排闹钟时带上的计划快照。
 *
 * 快照跟着 PendingIntent 走，闹钟响的时候不必再问任何人——
 * 到点那一刻网络可能正好不通，而"没收到提醒"是最不能接受的失败。
 *
 * [localId] 是**本地计划 id**：界面、导航、通知都只认它，
 * 后端的 plan_id 只在同步层出现。
 */
data class PlanSnapshot(
    val localId: Long,
    val title: String,
    val time: String,
    val medicines: List<String>,
)
