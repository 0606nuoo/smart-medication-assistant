package com.smartmedication.assistant.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 首页上「这一顿是几点」的两句文案。
 *
 * 抽成纯函数是为了能在 JVM 单测里钉住它们——
 * 界面上的话是给老人看的，写错了没人会拦。
 */
class HomeDisplayTest {

    @Test
    fun `推延过就显示推延后的时刻`() {
        assertEquals(
            "08:10",
            displayDoseTime(scheduledTime = "08:00", delayedTime = "08:10"),
        )
    }

    @Test
    fun `没推延就显示原定时刻`() {
        assertEquals(
            "08:00",
            displayDoseTime(scheduledTime = "08:00", delayedTime = null),
        )
    }

    @Test
    fun `推延过要标出原定时刻`() {
        assertEquals(
            "原定 08:00 · 已推迟",
            delayedHint(scheduledTime = "08:00", delayedTime = "08:10"),
        )
    }

    @Test
    fun `没推延就没有这行说明`() {
        assertNull(delayedHint(scheduledTime = "08:00", delayedTime = null))
    }
}
