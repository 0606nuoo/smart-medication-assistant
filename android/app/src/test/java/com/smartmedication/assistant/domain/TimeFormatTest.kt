package com.smartmedication.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 计划时间的格式处理。
 *
 * 补零这件事看着像小事，实际上决定了后端能不能挑对"下一顿"——
 * 后端是按**字符串比较**挑的（`backend/main.py` 的 `row["time"] >= current_time`）。
 */
class TimeFormatTest {

    @Test
    fun `补零后与后端的字符串比较才对得上`() {
        assertEquals("09:00", TimeFormat.normalize("9:00"))
        assertEquals("09:05", TimeFormat.normalize("9:5"))
        assertEquals("20:00", TimeFormat.normalize("20:00"))
        assertEquals("08:00", TimeFormat.normalize("08:00"))
    }

    @Test
    fun `已经是标准格式就原样返回`() {
        assertEquals("00:00", TimeFormat.normalize("00:00"))
        assertEquals("23:59", TimeFormat.normalize("23:59"))
    }

    @Test
    fun `首尾空格不算错`() {
        assertEquals("09:00", TimeFormat.normalize("  9:00 "))
    }

    @Test
    fun `非法时间返回 null`() {
        assertNull(TimeFormat.normalize("24:00"))
        assertNull(TimeFormat.normalize("9:60"))
        assertNull(TimeFormat.normalize("9"))
        assertNull(TimeFormat.normalize(""))
        assertNull(TimeFormat.normalize("abc"))
    }

    @Test
    fun `isValid 与 normalize 结论一致`() {
        assertTrue(TimeFormat.isValid("9:00"))
        assertFalse(TimeFormat.isValid("24:00"))
    }

    @Test
    fun `当前时刻是零填充的 HH mm`() {
        assertTrue(TimeFormat.nowTime().matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$")))
    }
}
