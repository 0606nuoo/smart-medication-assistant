package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 「这一顿现在到底是几点」。
 *
 * 老人点了「10 分钟后提醒」之后，这一顿的真实时刻就变了（08:00 → 08:10）。
 * 首页的卡片、列表行、时间闸门、漏服判定**全都得用同一个时刻**，
 * 否则界面说 08:00、闹钟 08:10 响、状态在 09:00 就报「待确认」——
 * 三句话互相打架。
 *
 * 所以这个判定只能是**一个纯函数**：所有消费方都来问它，别各自算一遍。
 */
class DoseTimingTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 1)

    private fun plan(time: String = "08:00", localId: Long = 1L) = LocalPlan(
        localId = localId,
        title = "早间服药",
        time = time,
        medicines = emptyList(),
    )

    private fun snoozeRecord(
        planLocalId: Long = 1L,
        target: LocalDateTime,
        recordDate: String = today.toString(),
        status: DoseStatus = DoseStatus.PENDING,
    ) = LocalDoseRecord(
        localId = 99L,
        planLocalId = planLocalId,
        titleSnapshot = "早间服药",
        date = recordDate,
        time = "08:00",
        status = status,
        delayMinutes = 10,
        snoozeUntil = target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )

    @Test
    fun `没有推延时就是计划时刻`() {
        val timing = DoseTiming.of(plan(), emptyList(), today)

        assertEquals("08:00", timing.scheduledTime)
        assertEquals("08:00", timing.effectiveTime)
        assertFalse("没推延就不算推迟", timing.delayed)
        assertEquals(LocalDateTime.of(today, java.time.LocalTime.of(8, 0)), timing.effectiveAt)
    }

    @Test
    fun `待完成的推延记录把这一顿推到新的时刻`() {
        val records = listOf(snoozeRecord(target = today.atTime(8, 10)))

        val timing = DoseTiming.of(plan(), records, today)

        assertTrue("有推延就要标出来", timing.delayed)
        assertEquals("08:00", timing.scheduledTime)
        assertEquals("08:10", timing.effectiveTime)
        assertEquals(LocalDateTime.of(today, java.time.LocalTime.of(8, 10)), timing.effectiveAt)
    }

    @Test
    fun `已经确认的记录不算推延`() {
        val records = listOf(
            snoozeRecord(
                target = today.atTime(8, 10),
                status = DoseStatus.COMPLETED,
            ),
        )

        val timing = DoseTiming.of(plan(), records, today)

        assertFalse("吃完了就没有「推迟」这回事了", timing.delayed)
        assertEquals("08:00", timing.effectiveTime)
    }

    @Test
    fun `别的计划的推延不串台`() {
        val records = listOf(snoozeRecord(planLocalId = 2L, target = today.atTime(8, 10)))

        val timing = DoseTiming.of(plan(localId = 1L), records, today)

        assertFalse("别人的推延跟这条计划无关", timing.delayed)
        assertEquals("08:00", timing.effectiveTime)
    }

    @Test
    fun `二次推延取最新的那个`() {
        val records = listOf(
            snoozeRecord(target = today.atTime(8, 10)),
            snoozeRecord(target = today.atTime(8, 20)),
        )

        val timing = DoseTiming.of(plan(), records, today)

        assertEquals("08:20", timing.effectiveTime)
    }

    @Test
    fun `跨零点的推延不挂到当天的这一顿上`() {
        // 23:50 那一顿推到**次日** 00:05：那一顿归属日仍是 23:50 那天。
        val records = listOf(
            snoozeRecord(
                target = today.plusDays(1).atTime(0, 5),
                recordDate = today.toString(),
            ),
        )

        val timing = DoseTiming.of(plan(time = "23:50"), records, today)

        assertFalse("跨到第二天就不算当天的这一顿", timing.delayed)
        assertEquals("23:50", timing.effectiveTime)
    }

    @Test
    fun `推延时刻早于计划时刻的不采用`() {
        // 脏数据/时钟被拨过都可能造成这种；宁可显示原定时刻，也不显示一个更早的时刻。
        val records = listOf(snoozeRecord(target = today.atTime(7, 50)))

        val timing = DoseTiming.of(plan(), records, today)

        assertFalse("推延只会往后推", timing.delayed)
        assertEquals("08:00", timing.effectiveTime)
    }

    @Test
    fun `计划时刻非法时没有生效时刻`() {
        val timing = DoseTiming.of(plan(time = ""), emptyList(), today)

        assertNull("空时刻排不了闹钟，也算不出生效时刻", timing.effectiveAt)
        assertEquals("", timing.effectiveTime)
        assertFalse(timing.delayed)
    }
}
