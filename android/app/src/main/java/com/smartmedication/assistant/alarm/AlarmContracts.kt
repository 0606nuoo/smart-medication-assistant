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

    /** 通知点击后跳转到服药提醒页时携带的本地计划 id。 */
    const val EXTRA_OPEN_PLAN_LOCAL_ID = "com.smartmedication.assistant.extra.OPEN_PLAN_LOCAL_ID"
}
