package com.smartmedication.assistant.ui.theme

/**
 * 设置页每行的**圆形图标片**配色。
 *
 * 参考的是 Android 系统设置页：每个条目前面一个圆底的小图标，
 * 底色是这一类条目的"色系"（蓝 / 绿 / 红 / 橙 / 紫 / 灰），圆底里是深色的图标。
 *
 * 同样是**纯 Kotlin 的 Int**（不引 Compose）——前景与圆底的对比度由
 * `IconContrastTest` 钉在 ≥ 4.5:1（WCAG AA）。
 *
 * 圆底只是装饰（上面没有文字），真正要保证的是**图标本身看得清**。
 */
object IconPalette {

    /** 一组图标片配色：圆底 + 图标前景。 */
    data class Entry(
        val background: Int,
        val tint: Int,
    )

    // ---------- 浅色 ----------

    /** 蓝：服药计划。 */
    val PLAN_LIGHT = Entry(0xFFE8F0FE.toInt(), 0xFF174EA6.toInt())

    /** 绿：提醒总开关。 */
    val REMINDER_LIGHT = Entry(0xFFE6F4EA.toInt(), 0xFF137333.toInt())

    /** 红：通知提醒。 */
    val NOTIFICATION_LIGHT = Entry(0xFFFCE8E6.toInt(), 0xFFB3261E.toInt())

    /** 橙：精确闹钟。 */
    val ALARM_LIGHT = Entry(0xFFFEF7E0.toInt(), 0xFFA05000.toInt())

    /** 青：稍后提醒时长。 */
    val SNOOZE_LIGHT = Entry(0xFFE0F2FE.toInt(), 0xFF01579B.toInt())

    /** 紫：字号。 */
    val TEXT_LIGHT = Entry(0xFFF3E8FD.toInt(), 0xFF681DA8.toInt())

    /** 玫红：服药记录。首页那三组的色系要分得开——蓝=计划、玫红=记录、灰=设置。 */
    val HISTORY_LIGHT = Entry(0xFFFCE4EC.toInt(), 0xFFA3155C.toInt())

    /** 灰：同步、关于这类中性条目。 */
    val NEUTRAL_LIGHT = Entry(0xFFE8EAED.toInt(), 0xFF3C4043.toInt())

    // ---------- 深色 ----------

    val PLAN_DARK = Entry(0xFF1A3A5F.toInt(), 0xFFA8C7FA.toInt())

    val REMINDER_DARK = Entry(0xFF123D1E.toInt(), 0xFF81C995.toInt())

    val NOTIFICATION_DARK = Entry(0xFF4A1A16.toInt(), 0xFFF2B8B5.toInt())

    val ALARM_DARK = Entry(0xFF4A3410.toInt(), 0xFFFDD663.toInt())

    val SNOOZE_DARK = Entry(0xFF0B3A52.toInt(), 0xFF9CD0F5.toInt())

    val TEXT_DARK = Entry(0xFF381E50.toInt(), 0xFFD7AEFB.toInt())

    val HISTORY_DARK = Entry(0xFF4A1030.toInt(), 0xFFF5A8C8.toInt())

    val NEUTRAL_DARK = Entry(0xFF303134.toInt(), 0xFFBDC1C6.toInt())
}
