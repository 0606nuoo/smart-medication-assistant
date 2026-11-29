package com.smartmedication.assistant.alarm

import com.smartmedication.assistant.data.prefs.AlarmStateEntry
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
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

    private fun at(
        planTime: String,
        handledDate: String?,
        now: LocalDateTime,
        repeat: RepeatRule = RepeatRule(),
    ): LocalDateTime? =
        ReminderScheduler.computeNextTrigger(planTime, handledDate, now, repeat)?.let {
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

    // ---------- 重复规则：下一个服药日 ----------

    /**
     * 2026-11-04 是**周三**（ISO 星期 3）。
     * 下面的用例都用它当基准，别改日期。
     */
    private val wednesday = LocalDateTime.of(2026, 11, 4, 7, 30)

    private fun weekly(vararg days: Int) = RepeatRule(
        type = RepeatType.WEEKLY,
        daysOfWeek = days.toSet(),
    )

    @Test
    fun `每周一三五 响完排到下一个服药日 不是周二`() {
        // 周三 07:30 响完这一顿 → 下一个服药日是**周五**（11-06），
        // **不是周四**（周四不是服药日）。
        val next = at("08:00", "2026-11-04", wednesday, weekly(1, 3, 5))

        assertEquals(LocalDateTime.of(2026, 11, 6, 8, 0), next)
    }

    @Test
    fun `每周一三五 周二不该响`() {
        // 周二不是服药日 → 不管几点开 App，下一次都排在**周三**。
        // 周二 07:30（还没到点）→ 周三 08:00。
        val tuesday = LocalDateTime.of(2026, 11, 3, 7, 30)
        assertEquals(
            LocalDateTime.of(2026, 11, 4, 8, 0),
            at("08:00", null, tuesday, weekly(1, 3, 5)),
        )

        // 周二 09:00（已经过了点）→ 下一个服药日仍是**周三**（明天，还没到）。
        val tuesdayAfter = LocalDateTime.of(2026, 11, 3, 9, 0)
        assertEquals(
            LocalDateTime.of(2026, 11, 4, 8, 0),
            at("08:00", null, tuesdayAfter, weekly(1, 3, 5)),
        )
    }

    @Test
    fun `每周只选周三 就排在下一个周三`() {
        assertEquals(
            LocalDateTime.of(2026, 11, 11, 8, 0),
            at("08:00", "2026-11-04", wednesday, weekly(3)),
        )
    }

    @Test
    fun `今天不是服药日 且时刻已过 排到下一个服药日`() {
        // 周二（不是服药日）09:00 → 下一个服药日是**周三**（11-04）08:00。
        // ⚠️ 少了这一步就会排出一个**过去的时刻**（周二 08:00 < now），
        // 系统收到一个过去的闹钟会立刻触发 → 今天这一顿又响一遍。
        val tuesday = LocalDateTime.of(2026, 11, 3, 9, 0)
        assertEquals(
            LocalDateTime.of(2026, 11, 4, 8, 0),
            at("08:00", null, tuesday, weekly(3)),
        )
    }

    @Test
    fun `今天不是服药日 且时刻已过 排到的是将来`() {
        // 排出来的时刻一定在将来——过去时刻的闹钟会立刻触发。
        val tuesday = LocalDateTime.of(2026, 11, 3, 9, 0)
        val millis = ReminderScheduler.computeNextTrigger("08:00", null, tuesday, weekly(3))!!

        assertTrue(millis > tuesday.atZone(zone).toInstant().toEpochMilli())
    }

    @Test
    fun `开始日在未来时仍然排得上闹钟`() {
        // ⚠️ **这条最重要**：逐日扫的实现扫不到就返回 null，
        // 而 null 在重排里的含义是「这条计划排不了」→ 撤闹钟 + 删状态 →
        // **而且没有任何定时器会再把它排上** → 这条计划永远不响。
        val rule = RepeatRule(startDate = "2027-12-09")
        val next = at("08:00", null, wednesday, rule)

        assertEquals(LocalDateTime.of(2027, 12, 9, 8, 0), next)
    }

    @Test
    fun `开始日在未来时 相位按开始日对齐`() {
        // 每 2 天一次、锚点 2027-12-09 → 下一个服药日就是锚点那天。
        val rule = RepeatRule(
            type = RepeatType.INTERVAL,
            intervalDays = 2,
            startDate = "2027-12-09",
        )
        assertEquals(LocalDateTime.of(2027, 12, 9, 8, 0), at("08:00", null, wednesday, rule))
    }

    @Test
    fun `结束日已过就排不了`() {
        // 计划已过期 → 撤闹钟、不再响。
        val rule = RepeatRule(endDate = "2026-11-01")
        assertNull(at("08:00", null, wednesday, rule))
    }

    @Test
    fun `结束日当天还是要排`() {
        val rule = RepeatRule(endDate = "2026-11-04")
        assertEquals(
            LocalDateTime.of(2026, 11, 4, 8, 0),
            at("08:00", null, wednesday, rule),
        )
    }

    @Test
    fun `每周规则 落在当前这一分钟里仍算今天`() {
        // 今天（周三）是服药日，08:00:30 打开 → 08:00 那一顿还是今天的，
        // 别推到下周五。
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val next = at("08:00", null, now, weekly(1, 3, 5))

        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 1, 0), next)
    }

    @Test
    fun `非法时间在重复规则下也排不了`() {
        assertNull(at("乱写", null, wednesday, weekly(1, 3, 5)))
        assertNull(at("", null, wednesday, weekly(1, 3, 5)))
    }

    @Test
    fun `每天是重复规则的特例 行为不变`() {
        // 「每天」必须与加重复规则之前**完全一样**。
        assertEquals(
            LocalDateTime.of(2026, 11, 4, 8, 0),
            at("08:00", null, wednesday, RepeatRule()),
        )
        assertEquals(
            LocalDateTime.of(2026, 11, 5, 8, 0),
            at("08:00", "2026-11-04", wednesday, RepeatRule()),
        )
    }

    @Test
    fun `每 N 天一次 按锚点算下一个服药日`() {
        // 锚点 2026-11-04、每 2 天 → 下一个服药日是 11-06。
        val rule = RepeatRule(
            type = RepeatType.INTERVAL,
            intervalDays = 2,
            startDate = "2026-11-04",
        )
        assertEquals(
            LocalDateTime.of(2026, 11, 6, 8, 0),
            at("08:00", "2026-11-04", wednesday, rule),
        )
    }

    // ---------- 规则指纹：改了规则就得重排 ----------

    @Test
    fun `规则指纹变了就按新算的排`() {
        // 已排的是明天 08:00，但新规则算出的是下周五 → 保留旧的就会**在非服药日响**。
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = nowMillis + 60_000,
            repeatKey = weekly(1, 3, 5).key(),
        )
        val candidate = LocalDateTime.of(2026, 11, 6, 8, 0)
            .atZone(zone).toInstant().toEpochMilli()

        assertEquals(
            candidate,
            ReminderScheduler.resolveTrigger(
                entry = entry,
                planTime = "08:00",
                candidate = candidate,
                nowMillis = nowMillis,
                handledToday = false,
                repeatKey = weekly(1, 3).key(),
            ),
        )
    }

    @Test
    fun `改了结束日期必须换掉已排的闹钟`() {
        // ⚠️ **结束日不进 key 会有真后果**：用户把结束日期从 12-31 改成 11-30 →
        // key 相同 → 认为「规则没变」→ 保留已排的闹钟 → **已过期的计划还在响**。
        val oldRule = weekly(1, 3, 5).copy(endDate = "2026-12-31")
        val newRule = weekly(1, 3, 5).copy(endDate = "2026-11-30")
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = nowMillis + 60_000,
            repeatKey = oldRule.key(),
        )
        val candidate = LocalDateTime.of(2026, 11, 30, 8, 0)
            .atZone(zone).toInstant().toEpochMilli()

        assertEquals(
            candidate,
            ReminderScheduler.resolveTrigger(
                entry = entry,
                planTime = "08:00",
                candidate = candidate,
                nowMillis = nowMillis,
                handledToday = false,
                repeatKey = newRule.key(),
            ),
        )
    }

    @Test
    fun `规则没变就保持已排的闹钟 不往后推`() {
        val rule = weekly(1, 3, 5)
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = nowMillis + 60_000,
            repeatKey = rule.key(),
        )
        assertEquals(
            nowMillis + 60_000,
            ReminderScheduler.resolveTrigger(
                entry = entry,
                planTime = "08:00",
                candidate = nowMillis + 600_000,
                nowMillis = nowMillis,
                handledToday = false,
                repeatKey = rule.key(),
            ),
        )
    }

    @Test
    fun `升级前的老状态 没有指纹就重排一次`() {
        // 老状态读出来 repeatKey = ""，与任何计划都不相等 → 判成「规则变了」→ 重排。
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 60_000)
        assertEquals(
            nowMillis + 600_000,
            ReminderScheduler.resolveTrigger(
                entry = entry,
                planTime = "08:00",
                candidate = nowMillis + 600_000,
                nowMillis = nowMillis,
                handledToday = false,
                repeatKey = RepeatRule().key(),
            ),
        )
    }

    @Test
    fun `指纹必须带上开始日与结束日`() {
        // 漏了首尾日期：用户改了边界就看不出规则变了 → 已过期的计划还在响。
        val base = weekly(1, 3, 5)
        assertTrue(base.key() != base.copy(startDate = "2026-11-04").key())
        assertTrue(base.key() != base.copy(endDate = "2026-12-05").key())
    }

    // ---------- 响完之后续排 ----------

    private fun snapshot(repeat: RepeatRule = RepeatRule()) = PlanSnapshot(
        localId = 1L,
        title = "早间服药",
        time = "08:00",
        medicines = listOf("A类药物 × 1"),
        repeat = repeat,
    )

    @Test
    fun `响完之后排到下一个服药日`() {
        val outcome = ReminderScheduler.computeHandled(
            plan = snapshot(weekly(1, 3, 5)),
            previous = null,
            now = wednesday,
        )

        assertEquals(
            LocalDateTime.of(2026, 11, 6, 8, 0),
            java.time.Instant.ofEpochMilli(outcome.triggerAt!!).atZone(zone).toLocalDateTime(),
        )
    }

    @Test
    fun `响完之后状态里必须记住规则指纹`() {
        // ⚠️ 漏了的话「绝不把已有闹钟往后推」的保护网对响过铃的计划**永久失效**：
        // 每次重排都判成「规则变了」→ 直接返回 candidate。
        val rule = weekly(1, 3, 5)
        val outcome = ReminderScheduler.computeHandled(
            plan = snapshot(rule),
            previous = null,
            now = wednesday,
        )

        assertEquals(rule.key(), outcome.entry.repeatKey)
    }

    @Test
    fun `响完之后状态记下今天已处理`() {
        val outcome = ReminderScheduler.computeHandled(
            plan = snapshot(),
            previous = null,
            now = wednesday,
        )

        assertEquals("2026-11-04", outcome.entry.handledDate)
    }

    @Test
    fun `规则过期后响完不再排`() {
        // 结束日已过 → 没有下一次 → 不排（triggerAt 为 null）。
        val outcome = ReminderScheduler.computeHandled(
            plan = snapshot(RepeatRule(endDate = "2026-11-01")),
            previous = null,
            now = wednesday,
        )

        assertNull(outcome.triggerAt)
    }

    @Test
    fun `规则过期后响完保留原来的时刻 不抹成 0`() {
        val outcome = ReminderScheduler.computeHandled(
            plan = snapshot(RepeatRule(endDate = "2026-11-01")),
            previous = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis),
            now = wednesday,
        )

        assertEquals(nowMillis, outcome.entry.nextTriggerAt)
    }

    @Test
    fun `每天的续排还是明天`() {
        val outcome = ReminderScheduler.computeHandled(
            plan = snapshot(),
            previous = null,
            now = wednesday,
        )

        assertEquals(
            LocalDateTime.of(2026, 11, 5, 8, 0),
            java.time.Instant.ofEpochMilli(outcome.triggerAt!!).atZone(zone).toLocalDateTime(),
        )
    }
}
