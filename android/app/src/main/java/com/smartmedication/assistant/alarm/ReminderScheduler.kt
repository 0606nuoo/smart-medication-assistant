package com.smartmedication.assistant.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.smartmedication.assistant.data.prefs.AlarmStateEntry
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.RepeatRule
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** 本地计划 id 的上限：闹钟请求码与通知 id 都只能是 Int，超了就无法可靠对应。 */
const val MAX_PLAN_LOCAL_ID = 2_147_483_647L

/**
 * 把本地计划 id 换成闹钟请求码与通知共用的槽位号。
 *
 * 越界时必须当场报错，不能静默截断——否则通知可能发到或撤掉别的计划上。
 */
fun reminderSlotId(planLocalId: Long): Int {
    require(planLocalId in 1..MAX_PLAN_LOCAL_ID) { "本地计划 id 越界：$planLocalId" }
    return planLocalId.toInt()
}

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
            val candidate = computeNextTrigger(
                planTime = plan.time,
                handledDate = entry?.handledDate,
                now = now,
                repeat = plan.repeat,
            )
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
                repeatKey = plan.repeat.key(),
            )
            setAlarm(plan, triggerAt)
            state[plan.localId] = alarmStateEntry(
                planTime = plan.time,
                nextTriggerAt = triggerAt,
                handledDate = entry?.handledDate,
                repeat = plan.repeat,
            )
        }

        store.saveAlarmState(state)
    }

    /**
     * 标记"今天这一顿已经处理了"（响过铃，或用户已确认）。
     *
     * 随后把每日闹钟挪到**下一个服药日**——**今天不再打扰**，但后面的提醒要留着。
     *
     * ⚠️ **规则解不出来就不重排**（既不按「每天」排，也不撤掉现有的）：
     * App 升级前排的闹钟 PendingIntent 仍然活着，extras 里没有重复规则 →
     * 按「每天」续排会给**非服药日**排上闹钟。
     *
     * @param cancelPendingSnooze 是否撤掉待发的稍后提醒。默认 true：
     *   **每日闹钟响了，就该撤掉待发的 snooze**——
     *   否则「08:00 每日闹钟响 → 用户之前点过稍后提醒」的话，
     *   08:05 的 snooze 还会再响一次 → **同一顿药两次通知**，
     *   老人可能因此**吃两次药**。
     *   排稍后提醒的流程传 false（它自己要排 snooze，见 [scheduleSnooze]）。
     */
    suspend fun markHandledToday(plan: PlanSnapshot, cancelPendingSnooze: Boolean = true) {
        val state = store.alarmState().toMutableMap()
        val now = LocalDateTime.now()
        val outcome = computeHandled(plan, state[plan.localId], now)

        cancelDaily(plan.localId)
        if (cancelPendingSnooze) {
            cancelSnooze(plan.localId)
        }
        if (outcome.triggerAt != null) {
            setAlarm(plan, outcome.triggerAt)
        }
        state[plan.localId] = outcome.entry
        store.saveAlarmState(state)
    }

    /**
     * 排一次性的"稍后提醒"。
     *
     * ⚠️ **稍后提醒顶替这一顿的每日闹钟**：
     *
     * 不撤每日闹钟的话，用户 07:55 点「10 分钟后提醒」→ 08:00 每日闹钟响 →
     * 08:05 snooze 又响 → **同一顿药两次通知**——老人可能因此**吃两次药**。
     *
     * 但**不能只是撤掉**：撤了就得有人把下一个服药日的闹钟排回来，
     * 否则这条计划会静默到「下一次重排」为止——
     * 而下一次重排可能永远不来（用户不再打开 App 的话）。
     * [markHandledToday] 做的正是这件事：撤掉今天这一顿、排到下一个服药日。
     *
     * ⚠️ **撤每日闹钟与排稍后提醒互不干扰**：两个 PendingIntent 的
     * requestCode 相同但 **action 不同**（见 [snoozePendingIntent] 的注释），
     * 撤每日闹钟碰不到稍后提醒。
     * 真正要当心的是 [markHandledToday] 里的 `cancelSnooze`——
     * 它要是排在排稍后提醒**之后**，刚排好的 snooze 就被自己撤掉了。
     * 所以这里显式传 `cancelPendingSnooze = false`，**不靠调用顺序兜底**。
     */
    suspend fun scheduleSnooze(plan: PlanSnapshot, triggerAtMillis: Long) {
        // 稍后提醒**顶替**这一顿的每日闹钟：撤掉今天这一顿，
        // 把下一个服药日的闹钟排回来（cancelPendingSnooze = false：
        // 下面的 snooze 还没排，别把自己撤了）。
        markHandledToday(plan, cancelPendingSnooze = false)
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
        dailyPendingIntent(
            planLocalId = plan.localId,
            title = plan.title,
            time = plan.time,
            medicines = plan.medicines,
            repeatKey = plan.repeat.key(),
        )

    private fun dailyPendingIntent(
        planLocalId: Long,
        title: String = "",
        time: String = "",
        medicines: List<String> = emptyList(),
        repeatKey: String = "",
    ): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_DAILY
            putExtra(AlarmContracts.EXTRA_PLAN_LOCAL_ID, planLocalId)
            putExtra(AlarmContracts.EXTRA_PLAN_TITLE, title)
            putExtra(AlarmContracts.EXTRA_PLAN_TIME, time)
            putExtra(AlarmContracts.EXTRA_PLAN_MEDICINES, medicines.toTypedArray())
            // 重复规则跟着 PendingIntent 走：闹钟链路里**没有网络**，
            // 响完要挪到「下一个服药日」全靠这个指纹。
            putExtra(AlarmContracts.EXTRA_REPEAT_KEY, repeatKey)
        }
        return PendingIntent.getBroadcast(
            appContext,
            dailyRequestCode(planLocalId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun snoozePendingIntent(plan: PlanSnapshot): PendingIntent =
        snoozePendingIntent(
            planLocalId = plan.localId,
            title = plan.title,
            time = plan.time,
            medicines = plan.medicines,
            repeatKey = plan.repeat.key(),
        )

    private fun snoozePendingIntent(
        planLocalId: Long,
        title: String = "",
        time: String = "",
        medicines: List<String> = emptyList(),
        repeatKey: String = "",
    ): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(AlarmContracts.EXTRA_PLAN_LOCAL_ID, planLocalId)
            putExtra(AlarmContracts.EXTRA_PLAN_TITLE, title)
            putExtra(AlarmContracts.EXTRA_PLAN_TIME, time)
            putExtra(AlarmContracts.EXTRA_PLAN_MEDICINES, medicines.toTypedArray())
            putExtra(AlarmContracts.EXTRA_REPEAT_KEY, repeatKey)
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

        /**
         * 每日提醒的请求码 = 本地计划 id。
         *
         * **身份靠 intent 的 extras**（带真正的本地 id），请求码只是去重键。
         */
        fun dailyRequestCode(planLocalId: Long): Int = reminderSlotId(planLocalId)

        /**
         * 稍后提醒的请求码：与每日提醒**同码**，靠 intent 的 action 区分。
         */
        fun snoozeRequestCode(planLocalId: Long): Int = dailyRequestCode(planLocalId)

        /** 降级闹钟的时间窗：15 分钟内择机触发。 */
        private const val INEXACT_WINDOW_MILLIS = 15 * 60 * 1000L

        /**
         * 造一条闹钟状态。
         *
         * **两条写路径（[rescheduleAll] 与 [markHandledToday]）都走这里**：
         * 写 `repeatKey` 的地方**一处都不能漏**——
         * 漏了 [markHandledToday] 那处的话，只要闹钟响过一次，
         * `entry.repeatKey` 就永远是 `""` → 每次重排都判成「规则变了」→
         * 直接返回 candidate → 「绝不把已有闹钟往后推」这条保护网
         * 对这条计划**永久失效**（而且两条路径的行为会不一致）。
         */
        fun alarmStateEntry(
            planTime: String,
            nextTriggerAt: Long,
            handledDate: String?,
            repeat: RepeatRule,
        ): AlarmStateEntry = AlarmStateEntry(
            scheduledTime = planTime,
            nextTriggerAt = nextTriggerAt,
            handledDate = handledDate,
            repeatKey = repeat.key(),
        )

        /**
         * 「今天这一顿处理过了」的续排结果。
         *
         * 抽成纯函数是为了**能在 JVM 单测里直接验**——
         * 闹钟调度本身要 Android Context，单测里起不来；
         * 但"响完之后要排到下一个服药日、状态里要记住规则指纹"
         * 这两条正是最该被钉住的不变量。
         */
        data class HandledOutcome(
            /** 要排到几点；null = 规则已过期，排不了（不该再排）。 */
            val triggerAt: Long?,
            /** 要写进闹钟状态表的那一条。 */
            val entry: AlarmStateEntry,
        )

        /**
         * 响完（或用户确认服用后）算出的续排结果。
         *
         * - 闹钟挪到**下一个服药日**（不是固定 +1 天）；
         * - 规则已过期（`end_date` 过了）→ 没有下一次 → 不排；
         * - 状态里**必须记住规则指纹**（[AlarmStateEntry.repeatKey]）。
         */
        fun computeHandled(
            plan: PlanSnapshot,
            previous: AlarmStateEntry?,
            now: LocalDateTime,
        ): HandledOutcome {
            val today = now.toLocalDate().toString()
            val candidate = computeNextTrigger(
                planTime = plan.time,
                handledDate = today,
                now = now,
                repeat = plan.repeat,
            )
            return HandledOutcome(
                triggerAt = candidate,
                entry = alarmStateEntry(
                    planTime = plan.time,
                    // 排不了下一次时保留原来那条的时刻，不把它抹成 0。
                    nextTriggerAt = candidate ?: previous?.nextTriggerAt ?: 0L,
                    handledDate = today,
                    repeat = plan.repeat,
                ),
            )
        }

        /**
         * 下一次触发时刻（epoch millis）。
         *
         * 排的是**下一个服药日**——按重复规则算，不是固定「明天」。
         *
         * ## 两条不变
         *
         * 1. **当前这一分钟仍算今天**（对齐后端的 `>=` 语义）。
         *    08:00:30 打开 App，08:00 那一顿还是今天的——
         *    否则界面显示"下一次服药 08:00"，用户却永远等不到通知。
         * 2. **非法时间返回 null**（排不了）。
         *
         * ## ⚠️ 必须解析式地算，不能逐日扫
         *
         * 如果用「从起点逐日扫，最多 N 天」，扫不到就返回 null——
         * 而 null 在 [rescheduleAll] 里的含义是「这条计划排不了闹钟」→
         * **撤闹钟 + 删状态**。于是「`start_date` 在 N 天之外」的计划会被误判成过期，
         * **而没有任何定时器会再把它排上**（重排只发生在：进程启动、计划改动、
         * 设置开关、闹钟自己响）→ **这条计划永远不响**。
         *
         * [RepeatRule.nextDoseOnOrAfter] 已经是解析式的，直接用它。
         * 它返回 null 只在「规则不可能再命中」时（结束日已过 / 每周没选星期 /
         * 间隔不大于 0 / 结束日早于开始日）——
         * **「还没到开始日」不是 null**（那时返回开始日本身）。
         *
         * @param planTime 计划时刻（`HH:mm`；不补零也认）。
         * @param handledDate 今天这一顿是否已经处理过（`yyyy-MM-dd`）。
         * @param now 当前时刻。
         * @param repeat 重复规则；默认「每天」。
         */
        fun computeNextTrigger(
            planTime: String,
            handledDate: String?,
            now: LocalDateTime,
            repeat: RepeatRule = RepeatRule(),
        ): Long? {
            val normalized = TimeFormat.normalize(planTime) ?: return null
            val time = LocalTime.parse(normalized)
            val today = now.toLocalDate()
            val todayAt = LocalDateTime.of(today, time)

            // 今天这一顿已经处理过（响过 / 已确认 / 被稍后提醒顶替）→ 从明天往后找。
            val from = if (handledDate == today.toString()) today.plusDays(1) else today

            // null = **真过期**（规则不可能再命中），不是「还没到」。
            var day = repeat.nextDoseOnOrAfter(from) ?: return null
            var at = LocalDateTime.of(day, time)

            if (day == today) {
                // 还没到点 → 就是今天这一顿。
                if (at.isAfter(now)) {
                    return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
                // **当前这一分钟仍算今天**：08:00:30 时 08:00 那一顿排在本分钟内，
                // 别推到明天。
                if (now.isBefore(at.plusMinutes(1))) {
                    return now.withSecond(0).plusMinutes(1)
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
                // 已经过去了（且不在当前这一分钟内）→ 找**下一个服药日**。
                // ⚠️ 这一步不能省：省了就会排出一个**过去的时刻**，
                // 系统收到一个过去的闹钟会立刻触发 → **今天这一顿又响一遍**。
                day = repeat.nextDoseOnOrAfter(today.plusDays(1)) ?: return null
                at = LocalDateTime.of(day, time)
            }
            return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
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
         *
         * @param repeatKey 当前计划的重复规则指纹（`RepeatRule.key()`）。
         *   与已排的不一致 → 规则改过了 → 按新算的排（与「计划改了时间」同一待遇）。
         *   不这样判的话，老规则排的闹钟会一直留着：
         *   老规则排明天 08:00、新规则算出下周三 → `existing < candidate` →
         *   保留旧的 → **明天照响，而那天根本不是服药日**。
         */
        fun resolveTrigger(
            entry: AlarmStateEntry?,
            planTime: String,
            candidate: Long,
            nowMillis: Long,
            handledToday: Boolean,
            repeatKey: String = "",
        ): Long {
            if (entry == null) return candidate
            // 计划改了时间：按新时间排。
            if (entry.scheduledTime != planTime) return candidate
            // 重复规则改了：按新规则排。
            // ⚠️ 老状态（升级前写的）的 repeatKey 是 ""，与任何计划都不相等 →
            // 自然判成「规则变了」→ 重排一次。
            if (entry.repeatKey != repeatKey) return candidate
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
    /**
     * 重复规则：这条计划**不是每天都吃**。
     *
     * 必须跟着快照走——闹钟链路里**没有网络**，
     * `ReminderReceiver` 只从 intent extras 还原快照，不问任何人。
     * 响完要把闹钟挪到**下一个服药日**，而那取决于规则。
     *
     * 默认「每天」：老路径（升级前的 PendingIntent）解不出规则时，
     * **不能回退成每天**——见 [ReminderReceiver] 里的处理。
     */
    val repeat: RepeatRule = RepeatRule(),
)
