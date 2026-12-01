package com.smartmedication.assistant.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 按钮的最小高度。
 *
 * 这些数字是**对老人的承诺**，不是随手定的：
 * - 页面级按钮 64dp（Flutter 时代就钉死了，迁移到 Compose 后丢了一半）；
 * - 对话框里的**确认**键 56dp——M3 默认的 40dp 太小，
 *   但把 64dp 搬进弹窗会变成怪物（AGENTS 明说过）。
 *
 * 折中取 56dp：比 64 小得多（弹窗撑得住），比 40 大一截（老人点得中）。
 */
class BigButtonsTest {

    @Test
    fun `页面级按钮的最小高度是 64dp`() {
        assertEquals(64f, BigButtonMinHeight.value)
    }

    @Test
    fun `对话框确认键的最小高度是 56dp`() {
        assertEquals(56f, DialogButtonMinHeight.value)
    }

    @Test
    fun `对话框确认键比页面按钮矮但仍比 M3 默认的 40dp 高`() {
        assertTrue(
            "对话框撑不下 64dp 的按钮（会变成怪物）",
            DialogButtonMinHeight.value < BigButtonMinHeight.value,
        )
        assertTrue(
            "M3 默认的 40dp 对老人太小",
            DialogButtonMinHeight.value > 40f,
        )
    }
}
