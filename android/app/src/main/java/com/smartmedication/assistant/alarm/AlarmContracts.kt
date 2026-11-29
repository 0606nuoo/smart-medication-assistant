package com.smartmedication.assistant.alarm

/** 闹钟与通知相关的约定。 */
object AlarmContracts {
    /** 服药提醒的通知渠道 id。 */
    const val CHANNEL_ID = "medication_reminders"

    /**
     * 闹钟广播里携带的**本地计划 id**。
     *
     * 本地优先之后，界面、导航、通知一律用本地 id；后端的 plan_id 只在同步层出现。
     */
    const val EXTRA_PLAN_LOCAL_ID = "com.smartmedication.assistant.extra.PLAN_LOCAL_ID"

    /** 闹钟广播里携带的计划名称。 */
    const val EXTRA_PLAN_TITLE = "com.smartmedication.assistant.extra.PLAN_TITLE"

    /** 闹钟广播里携带的计划时间（HH:mm）。 */
    const val EXTRA_PLAN_TIME = "com.smartmedication.assistant.extra.PLAN_TIME"

    /** 闹钟广播里携带的药物清单，形如「A类药物 × 1」。 */
    const val EXTRA_PLAN_MEDICINES = "com.smartmedication.assistant.extra.PLAN_MEDICINES"

    /**
     * 闹钟广播里携带的**重复规则指纹**（`RepeatRule.key()`）。
     *
     * 闹钟链路里**没有网络**——`ReminderReceiver` 只从 intent extras 还原快照，
     * 不问任何人。所以重复规则必须跟着 PendingIntent 走：
     * 响完要把闹钟挪到**下一个服药日**，而「下一个服药日」取决于规则。
     *
     * ⚠️ **解不出来时不能回退成「每天」**：App 升级前排的闹钟 PendingIntent
     * 仍然活着，extras 里没有这个 key → 解不出来 → 若回退成 DAILY →
     * `markHandledToday` 按「每天」排 → **给非服药日排上了闹钟**。
     * 正确做法是**解不出来就不重排**（既不按每天排，也不撤掉现有的）。
     */
    const val EXTRA_REPEAT_KEY = "com.smartmedication.assistant.extra.REPEAT_KEY"

    /** 通知点击后跳转到服药提醒页时携带的本地计划 id。 */
    const val EXTRA_OPEN_PLAN_LOCAL_ID = "com.smartmedication.assistant.extra.OPEN_PLAN_LOCAL_ID"
}
