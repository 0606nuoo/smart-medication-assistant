package com.smartmedication.assistant.alarm

import com.smartmedication.assistant.data.prefs.AlarmStateEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 闹钟排程规则。
 *
 * 这一刻决定"药到底响不响"，所以必须能确定性地验证——
 * 把"现在"作为参数传进被测函数，不依赖真实时钟。
 *
 * 规则必须与后端对齐：后端挑"下一顿"用的是 `row["time"] >= current_time`，
 * **当前这一分钟仍算今天**。两边不一致就会出现"界面说有药要吃，
 * 但永远等不到通知"。
 */
class ReminderSchedulerTest {

    private val zone = ZoneId.systemDefault()

    private fun at(planTime: String, handledDate: String?, now: LocalDateTime): LocalDateTime? =
        ReminderScheduler.computeNextTrigger(planTime, handledDate, now)?.let {
            java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime()
        }

    // ---------- 排程规则 ----------

    @Test
    fun `今天还没到就排今天`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 0), at("08:00", null, now))
    }

    @Test
    fun `今天已经过了就排明天`() {
        val now = LocalDateTime.of(2026, 11, 4, 9, 0)
        assertEquals(LocalDateTime.of(2026, 11, 5, 8, 0), at("08:00", null, now))
    }

    @Test
    fun `落在当前这一分钟里也排今天——这一顿不能被跳过`() {
        // 后端用 >= 比较，08:00 这一分钟里它仍算"今天的下一顿"，
        // 客户端必须对齐，否则界面显示要吃药却永远等不到通知。
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val next = at("08:00", null, now)
        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 1, 0), next)
        // 必须是**今天**：明天排这一顿就等于把今天的药跳过了。
        assertEquals(2026, next?.year)
        assertEquals(11, next?.monthValue)
        assertEquals(4, next?.dayOfMonth)
    }

    @Test
    fun `刚过一分钟就排明天`() {
        val now = LocalDateTime.of(2026, 11, 4, 8, 1, 1)
        assertEquals(LocalDateTime.of(2026, 11, 5, 8, 0), at("08:00", null, now))
    }

    @Test
    fun `今天已经处理过就排明天`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(
            LocalDateTime.of(2026, 11, 5, 8, 0),
            at("08:00", "2026-11-04", now),
        )
    }

    @Test
    fun `处理过的是昨天就不算今天处理过`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(
            LocalDateTime.of(2026, 11, 4, 8, 0),
            at("08:00", "2026-11-03", now),
        )
    }

    @Test
    fun `没补零的时间也能正确解析`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        assertEquals(LocalDateTime.of(2026, 11, 4, 9, 0), at("9:00", null, now))
    }

    @Test
    fun `非法时间排不了`() {
        assertNull(ReminderScheduler.computeNextTrigger("乱写", null, LocalDateTime.now()))
        assertNull(ReminderScheduler.computeNextTrigger("", null, LocalDateTime.now()))
    }

    @Test
    fun `触发时刻一定在将来`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        val millis = ReminderScheduler.computeNextTrigger("08:00", null, now)!!
        assertTrue(millis > now.atZone(zone).toInstant().toEpochMilli())
    }

    // ---------- 排到几点 ----------

    private val nowMillis = LocalDateTime.of(2026, 11, 4, 7, 30)
        .atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `没排过就按新算的排`() {
        assertEquals(
            nowMillis + 1000,
            ReminderScheduler.resolveTrigger(null, "08:00", nowMillis + 1000, nowMillis, false),
        )
    }

    @Test
    fun `计划改了时间就按新时间排`() {
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 60_000)
        assertEquals(
            nowMillis + 1000,
            ReminderScheduler.resolveTrigger(entry, "09:00", nowMillis + 1000, nowMillis, false),
        )
    }

    @Test
    fun `已排的过期了就按新算的排`() {
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis - 1000)
        assertEquals(
            nowMillis + 1000,
            ReminderScheduler.resolveTrigger(entry, "08:00", nowMillis + 1000, nowMillis, false),
        )
    }

    @Test
    fun `已排的更晚就往前挪`() {
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 600_000)
        assertEquals(
            nowMillis + 1000,
            ReminderScheduler.resolveTrigger(entry, "08:00", nowMillis + 1000, nowMillis, false),
        )
    }

    @Test
    fun `已排的更早就保持不动——绝不把已有闹钟往后推`() {
        // 往后推等于主动取消今天还没触发的提醒。
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 60_000)
        assertEquals(
            nowMillis + 60_000,
            ReminderScheduler.resolveTrigger(entry, "08:00", nowMillis + 600_000, nowMillis, false),
        )
    }

    @Test
    fun `今天已经处理过就排明天——不把今天又响一遍`() {
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = nowMillis + 60_000,
            handledDate = "2026-11-04",
        )
        val candidate = LocalDateTime.of(2026, 11, 5, 8, 0)
            .atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            candidate,
            ReminderScheduler.resolveTrigger(entry, "08:00", candidate, nowMillis, true),
        )
    }

    /**
     * 回归测试：**本地状态不能当作"系统里真有这个闹钟"的证据。**
     *
     * 系统重启、用户强制停止应用、应用更新，都会清空系统的闹钟表，
     * 而本地状态原封不动。如果因为"状态说已经排好了"就跳过 set，
     * 这些场景下就一个闹钟都不会有——等于"重启手机后再也不提醒"。
     *
     * 所以时刻取"已排时刻"与"新算时刻"里**较早**的那个，
     * 并且**每次都重新 set 一次**（由调用方保证）。
     */
    @Test
    fun `系统闹钟被清空后仍按已排的时刻补回来`() {
        // 状态说 08:00 已排好，但系统里的闹钟已经被清掉了。
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 1_800_000)
        val candidate = LocalDateTime.of(2026, 11, 5, 8, 0)
            .atZone(zone).toInstant().toEpochMilli()
        // 补回今天这一顿（较早的那个），而不是推到明天。
        assertEquals(
            nowMillis + 1_800_000,
            ReminderScheduler.resolveTrigger(entry, "08:00", candidate, nowMillis, false),
        )
    }
}
