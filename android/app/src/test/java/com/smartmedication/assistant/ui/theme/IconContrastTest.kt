package com.smartmedication.assistant.ui.theme

import com.smartmedication.assistant.ui.theme.StatusContrastTest.Companion.contrastRatio
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图标片的**对比度守卫**。
 *
 * 设置页每一行前面都有一个圆形彩色图标片。**图标看不清就等于没有这个条目**——
 * 老人扫一眼列表，全靠这些小圆块区分"这是吃药的还是这是设置的"。
 *
 * 规则：图标前景压在自己的圆底上，必须 ≥ 4.5:1（WCAG AA 对正文的要求）。
 * 浅色与深色两套各测一遍。
 */
class IconContrastTest {

    @Test
    fun `浅色图标片的图标在圆底上都看得清`() {
        assertContrast(IconPalette.PLAN_LIGHT, "服药计划（蓝）")
        assertContrast(IconPalette.REMINDER_LIGHT, "提醒（绿）")
        assertContrast(IconPalette.NOTIFICATION_LIGHT, "通知提醒（红）")
        assertContrast(IconPalette.ALARM_LIGHT, "精确闹钟（橙）")
        assertContrast(IconPalette.SNOOZE_LIGHT, "稍后提醒（青）")
        assertContrast(IconPalette.TEXT_LIGHT, "字号（紫）")
        assertContrast(IconPalette.HISTORY_LIGHT, "服药记录（玫红）")
        assertContrast(IconPalette.NEUTRAL_LIGHT, "中性条目（灰）")
    }

    @Test
    fun `深色图标片的图标在圆底上都看得清`() {
        assertContrast(IconPalette.PLAN_DARK, "服药计划（蓝）")
        assertContrast(IconPalette.REMINDER_DARK, "提醒（绿）")
        assertContrast(IconPalette.NOTIFICATION_DARK, "通知提醒（红）")
        assertContrast(IconPalette.ALARM_DARK, "精确闹钟（橙）")
        assertContrast(IconPalette.SNOOZE_DARK, "稍后提醒（青）")
        assertContrast(IconPalette.TEXT_DARK, "字号（紫）")
        assertContrast(IconPalette.HISTORY_DARK, "服药记录（玫红）")
        assertContrast(IconPalette.NEUTRAL_DARK, "中性条目（灰）")
    }

    private fun assertContrast(entry: IconPalette.Entry, what: String) {
        val ratio = contrastRatio(entry.tint, entry.background)
        assertTrue(
            "$what 的图标在圆底上的对比度只有 ${"%.2f".format(ratio)}:1，达不到 4.5:1",
            ratio >= MIN_CONTRAST,
        )
    }

    companion object {
        /** WCAG AA 对正文的要求。 */
        private const val MIN_CONTRAST = 4.5
    }
}
