package com.smartmedication.assistant.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 闹钟触发时刻的计算。
 *
 * 这一刻决定"药到底响不响"，所以必须能确定性地验证——
 * 把"现在"作为参数传进被测函数，不依赖真实时钟。
 */
class ReminderSchedulerTest {

    private val zone = ZoneId.systemDefault()

    private fun at(hhmm: String, now: LocalDateTime): LocalDateTime =
        java.time.Instant.ofEpochMilli(
            ReminderScheduler.nextOccurrenceMillis(hhmm, now)
        ).atZone(zone).toLocalDateTime()

    @Test
    fun `今天还没到就排今天`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 0), at("08:00", now))
    }

    @Test
    fun `今天已经过了就排明天`() {
        val now = LocalDateTime.of(2026, 11, 4, 9, 0)
        assertEquals(LocalDateTime.of(2026, 11, 5, 8, 0), at("08:00", now))
    }

    @Test
    fun `正好到点时排明天（这一分钟已经算过去了）`() {
        val now = LocalDateTime.of(2026, 11, 4, 8, 0)
        assertEquals(LocalDateTime.of(2026, 11, 5, 8, 0), at("08:00", now))
    }

    @Test
    fun `差一分钟也排今天`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 59)
        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 0), at("08:00", now))
    }

    @Test
    fun `没补零的时间也能正确解析`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(LocalDateTime.of(2026, 11, 4, 9, 0), at("9:00", now))
    }

    @Test
    fun `非法时间退化成一分后触发（而不是抛异常）`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(LocalDateTime.of(2026, 11, 4, 7, 31), at("乱写", now))
    }

    @Test
    fun `触发时刻一定在将来`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        val millis = ReminderScheduler.nextOccurrenceMillis("08:00", now)
        assertTrue(millis > now.atZone(zone).toInstant().toEpochMilli())
    }
}
