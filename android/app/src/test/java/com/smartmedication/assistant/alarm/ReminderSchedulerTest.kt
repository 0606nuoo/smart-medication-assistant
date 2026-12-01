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
        // ⚠️ **是 08:00 本身，不是 08:01**。
        // 这一顿的时刻就是 08:00:00——已经过去 30 秒了，
        // 排一个过去的时刻 = 系统立刻触发 = **立刻提醒**。
        // 原来这里排的是 08:01（下一分钟整点），
        // 那把"这一顿的时刻"换成了"下一分钟的时刻"，
        // 于是 08:00 那一顿被改排到 08:01 —— **晚一分钟的根因**。
        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 0, 0), next)
        // 必须是**今天**：明天排这一顿就等于把今天的药跳过了。
        assertEquals(2026, next?.year)
        assertEquals(11, next?.monthValue)
        assertEquals(4, next?.dayOfMonth)
    }

    @Test
    fun `触发时刻的秒与毫秒恒为零`() {
        // 排出来的时刻必须精确落在 HH:mm:00.000——
        // 秒数不为零就意味着闹钟会晚那么几秒/几十秒才响。
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val millis = ReminderScheduler.computeNextTrigger("08:00", null, now)!!
        val at = java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()
        assertEquals(0, at.second)
        assertEquals(0, at.nano)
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
    fun `还没到点时触发时刻一定在将来`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        val millis = ReminderScheduler.computeNextTrigger("08:00", null, now)!!
        assertTrue(millis > now.atZone(zone).toInstant().toEpochMilli())
    }

    @Test
    fun `落在当前这一分钟里时 排的是过去的时刻 让它立刻响`() {
        // 「过去的时刻」在当前这一分钟里是**正确**的表达：
        // 系统收到一个过去的闹钟会立刻触发 → 提醒立刻发出。
        // ⚠️ 这与「已过整分钟 → 找下一个服药日」是两条不同的分支，别混。
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val millis = ReminderScheduler.computeNextTrigger("08:00", null, now)!!
        assertTrue(millis < now.atZone(zone).toInstant().toEpochMilli())
    }

    // ---------- 排到几点 ----------

    private val nowMillis = LocalDateTime.of(2026, 11, 4, 7, 30)
        .atZone(zone).toInstant().toEpochMilli()

    /**
     * 解包 [ReminderScheduler.TriggerDecision]。
     *
     * 绝大多数用例要的是"排到几点"；真出 [ReminderScheduler.TriggerDecision.Keep]
     * 时直接让断言失败——那些用例要排闹钟，不许"别动"。
     */
    private fun resolveAt(
        entry: AlarmStateEntry?,
        planTime: String,
        candidate: Long,
        nowMillis: Long,
        handledToday: Boolean = false,
        repeatKey: String = "",
    ): Long {
        val decision = ReminderScheduler.resolveTrigger(
            entry = entry,
            planTime = planTime,
            candidate = candidate,
            nowMillis = nowMillis,
            handledToday = handledToday,
            repeatKey = repeatKey,
        )
        assertTrue(
            "期望排闹钟，实际是「别动」：$decision",
            decision is ReminderScheduler.TriggerDecision.Schedule,
        )
        return (decision as ReminderScheduler.TriggerDecision.Schedule).atMillis
    }

    @Test
    fun `没排过就按新算的排`() {
        assertEquals(
            nowMillis + 1000,
            resolveAt(null, "08:00", nowMillis + 1000, nowMillis),
        )
    }

    @Test
    fun `计划改了时间就按新时间排`() {
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 60_000)
        assertEquals(
            nowMillis + 1000,
            resolveAt(entry, "09:00", nowMillis + 1000, nowMillis),
        )
    }

    @Test
    fun `已排的过期了就按新算的排`() {
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis - 1000)
        assertEquals(
            nowMillis + 1000,
            resolveAt(entry, "08:00", nowMillis + 1000, nowMillis),
        )
    }

    @Test
    fun `已排的更晚就往前挪`() {
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 600_000)
        assertEquals(
            nowMillis + 1000,
            resolveAt(entry, "08:00", nowMillis + 1000, nowMillis),
        )
    }

    @Test
    fun `已排的更早就保持不动——绝不把已有闹钟往后推`() {
        // 往后推等于主动取消今天还没触发的提醒。
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 60_000)
        assertEquals(
            nowMillis + 60_000,
            resolveAt(entry, "08:00", nowMillis + 600_000, nowMillis),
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
            resolveAt(entry, "08:00", candidate, nowMillis, handledToday = true),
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
            resolveAt(entry, "08:00", candidate, nowMillis),
        )
    }

    // ---------- 刚响过的那一顿：不许再排一次 ----------

    /**
     * **「同一顿响两次」的钉子。**
     *
     * 08:00:00 的闹钟响了 → 进程被拉起 → [ReminderScheduler.rescheduleAll]
     * 与「响铃后的收尾」并发跑。重排算出来的新时刻 = **同一刻的 08:00:00**
     * （已经过去 30 毫秒），若把它再 `set` 一次，
     * 系统收到一个过去的闹钟会**立刻再触发一次** → 同一顿响两次 →
     * 通知 id 相同 → 后一条覆盖前一条 → 老人看到「晚了一分钟」。
     *
     * 所以：状态里排的就是这一顿的时刻、且它刚刚响过 → **别动它**。
     * 这一顿的收尾（撤今天这一顿、排下一个服药日、写 handledDate）
     * 由响铃那条链路负责，两边不抢。
     */
    @Test
    fun `刚响过的那一顿 重排不许再排一次`() {
        val firedAt = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val justAfter = firedAt + 30
        // 指纹与计划一致（规则没变）——响铃那条链路写进去的就是这个指纹。
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = firedAt,
            repeatKey = RepeatRule().key(),
        )

        val decision = ReminderScheduler.resolveTrigger(
            entry = entry,
            planTime = "08:00",
            candidate = firedAt,
            nowMillis = justAfter,
            handledToday = false,
            repeatKey = RepeatRule().key(),
        )

        assertEquals(
            ReminderScheduler.TriggerDecision.Keep,
            decision,
        )
    }

    @Test
    fun `刚响过很久之后 按新算的排——系统闹钟表被清空时也要能补上`() {
        // 「刚响过」的窗口只有一分钟。过了这一分钟，
        // 状态里的时刻就可能只是**残留**（系统里的闹钟被重启清掉了），
        // 这时必须按新算的排，否则今天这一顿永远排不上。
        val firedAt = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val muchLater = firedAt + 120_000
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = firedAt)
        val candidate = LocalDateTime.of(2026, 11, 5, 8, 0)
            .atZone(zone).toInstant().toEpochMilli()

        assertEquals(
            candidate,
            resolveAt(entry, "08:00", candidate, muchLater),
        )
    }

    @Test
    fun `没排过且正落在这一分钟里 排这一顿 让它立刻响`() {
        // 从没排过 + 计划时刻就在当前这一分钟内 → 排这一顿的时刻。
        // 系统收到一个过去的闹钟会立刻触发 → 立刻提醒。
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
            .atZone(zone).toInstant().toEpochMilli()
        val candidate = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()

        assertEquals(
            candidate,
            resolveAt(null, "08:00", candidate, now),
        )
    }

    @Test
    fun `已排的是别的时刻且正落在这一分钟里 按这一顿排`() {
        // 状态与实际不一致（老状态、规则改过又改回…）→ 以这一顿为准。
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
            .atZone(zone).toInstant().toEpochMilli()
        val candidate = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val entry = AlarmStateEntry(scheduledTime = "08:00", nextTriggerAt = nowMillis + 600_000)

        assertEquals(
            candidate,
            resolveAt(entry, "08:00", candidate, now),
        )
    }

    // ---------- 刚响过的那一顿：别再排它，但**下一个服药日必须排上** ----------

    /**
     * ⚠️ **这条是「同一顿响两次」那条修法的代价，必须盯住。**
     *
     * 「刚响过的那一顿」不许再 `set`（否则系统立刻再触发一次 = 响两次）。
     * 但**不能就这么什么也不排**：
     *
     * - 这一顿的收尾（撤今天这一顿、排下一个服药日、写 handledDate）
     *   原本由响铃那条链路（`markHandledToday`）负责；
     * - 而那条链路**不一定跑得到**——系统闹钟表被清空时
     *   （手机在服药时刻后**重启** / 应用被强停 / 应用更新）
     *   压根**没有广播来唤醒它**。
     *
     * 不排的话：这条计划**系统里一个闹钟都没有** → 明天也不响 →
     * 「重启手机后再也不提醒」。本地状态却还写着「已排 08:00」，
     * 看上去一切正常——这是最难查的一种坏。
     */
    @Test
    fun `刚响过的那一顿之后 这条计划仍然有闹钟——下一个服药日必须排上`() {
        val firedAt = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = firedAt,
            repeatKey = RepeatRule().key(),
        )

        val schedule = ReminderScheduler.planSchedule(entry, snapshot(), now)

        assertEquals(
            "下一个服药日（明天 08:00）必须排上",
            LocalDateTime.of(2026, 11, 5, 8, 0),
            java.time.Instant.ofEpochMilli(schedule!!.triggerAt!!)
                .atZone(zone).toLocalDateTime(),
        )
    }

    @Test
    fun `刚响过的那一顿之后 状态里记下今天已处理`() {
        // 不记的话下一轮重排又会把今天这一顿当成「还没处理」→ 又排一次。
        val firedAt = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = firedAt,
            repeatKey = RepeatRule().key(),
        )

        val schedule = ReminderScheduler.planSchedule(entry, snapshot(), now)

        assertEquals("2026-11-04", schedule!!.entry.handledDate)
    }

    @Test
    fun `刚响过的那一顿 排的是下一个服药日 不是今天这一顿`() {
        // 排今天这一顿（一个刚过去的时刻）= 系统立刻再触发 = 响两次。
        val firedAt = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = firedAt,
            repeatKey = RepeatRule().key(),
        )

        val schedule = ReminderScheduler.planSchedule(entry, snapshot(), now)

        assertTrue(
            "排的必须是将来的时刻（今天这一顿已经响过了）",
            schedule!!.triggerAt!! > now.atZone(zone).toInstant().toEpochMilli(),
        )
    }

    @Test
    fun `规则改了但排的还是同一顿的时刻 且刚响过 不重发通知`() {
        // 规则改了、但按新规则算出来的还是**今天这一顿的时刻**（比如把
        // 「每周一三五」改成「周一三五」，相位没变）→ 那还是**同一顿**，
        // 不该再响一次（通知 id 相同 → 后一条覆盖前一条）。
        // 规则变了要重排的是**下一个服药日**。
        val firedAt = LocalDateTime.of(2026, 11, 4, 8, 0, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val now = LocalDateTime.of(2026, 11, 4, 8, 0, 30)
        val entry = AlarmStateEntry(
            scheduledTime = "08:00",
            nextTriggerAt = firedAt,
            repeatKey = weekly(1, 3, 5).key(),
        )

        val decision = ReminderScheduler.resolveTrigger(
            entry = entry,
            planTime = "08:00",
            candidate = firedAt,
            nowMillis = now.atZone(zone).toInstant().toEpochMilli(),
            handledToday = false,
            repeatKey = weekly(1, 3).key(),
        )

        assertEquals(
            "同一顿不该再排一次",
            ReminderScheduler.TriggerDecision.Keep,
            decision,
        )
    }

    // ---------- handledDate：只进不退 ----------

    @Test
    fun `handledDate 只进不退——旧值不能被空值覆盖`() {
        // ⚠️ 「今天这一顿已经处理过」是一个**只能被推进**的事实。
        // 重排拿旧快照写回、把它覆盖成 null，是「响过铃又被改排」
        // 那条链上的最后一环 —— 之后每次重排都会以为今天还没处理。
        assertEquals(
            "2026-11-04",
            ReminderScheduler.mergeHandledDate("2026-11-04", null),
        )
    }

    @Test
    fun `handledDate 取较晚的那个`() {
        assertEquals(
            "2026-11-05",
            ReminderScheduler.mergeHandledDate("2026-11-04", "2026-11-05"),
        )
        assertEquals(
            "2026-11-05",
            ReminderScheduler.mergeHandledDate("2026-11-05", "2026-11-04"),
        )
    }

    @Test
    fun `handledDate 只有一个非空时取那个`() {
        assertEquals("2026-11-04", ReminderScheduler.mergeHandledDate("2026-11-04", null))
        assertEquals("2026-11-04", ReminderScheduler.mergeHandledDate(null, "2026-11-04"))
        assertNull(ReminderScheduler.mergeHandledDate(null, null))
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
    fun `今天不是服药日 且时刻已过 排的是将来`() {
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

        // ⚠️ 与「每天」分支**完全一致**：是这一顿的时刻 08:00，不是 08:01。
        // 两个分支不一致的话，同一条规则在不同 type 下会排出不同的时刻。
        assertEquals(LocalDateTime.of(2026, 11, 4, 8, 0, 0), next)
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
            resolveAt(
                entry = entry,
                planTime = "08:00",
                candidate = candidate,
                nowMillis = nowMillis,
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
            resolveAt(
                entry = entry,
                planTime = "08:00",
                candidate = candidate,
                nowMillis = nowMillis,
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
            resolveAt(
                entry = entry,
                planTime = "08:00",
                candidate = nowMillis + 600_000,
                nowMillis = nowMillis,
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
            resolveAt(
                entry = entry,
                planTime = "08:00",
                candidate = nowMillis + 600_000,
                nowMillis = nowMillis,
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

    // ---------- 稍后提醒顶替了这一顿 ----------

    /**
     * 「稍后提醒」是**顶替**这一顿的每日闹钟，不是追加一个。
     *
     * 重建路径（进程重启 / 强停之后重排）也必须守这条：
     * 每日闹钟若还落在被顶替的那一顿上 → 每日闹钟与稍后提醒各响一次 →
     * **同一顿药两次通知** → 老人可能因此吃两次药。
     */
    @Test
    fun `这一顿被稍后提醒顶替时 每日闹钟排到下一个服药日`() {
        val plan = snapshot()
        val pending = PendingSnooze(
            plan = plan,
            triggerAt = LocalDateTime.of(2026, 11, 4, 8, 5)
                .atZone(zone).toInstant().toEpochMilli(),
            occurrenceDate = "2026-11-04",
        )
        val now = LocalDateTime.of(2026, 11, 4, 7, 55)

        // ⚠️ **状态表是空的**（解码失败 / 被清空）——这正是最危险的那种情况：
        // 没有 handledDate，每日闹钟会排到今天 08:00，跟稍后提醒撞车。
        val schedule = ReminderScheduler.planSchedule(
            entry = null,
            plan = plan,
            now = now,
            pendingSnooze = pending,
        )

        assertEquals(
            "被顶替的这一顿不能再排每日闹钟（下一个服药日 08:00）",
            LocalDateTime.of(2026, 11, 5, 8, 0),
            java.time.Instant.ofEpochMilli(schedule!!.triggerAt!!)
                .atZone(zone).toLocalDateTime(),
        )
        assertEquals("2026-11-04", schedule.entry.handledDate)
    }

    @Test
    fun `昨天的稍后提醒不影响今天的每日闹钟`() {
        val plan = snapshot()
        val pending = PendingSnooze(
            plan = plan,
            triggerAt = LocalDateTime.of(2026, 11, 4, 8, 5)
                .atZone(zone).toInstant().toEpochMilli(),
            occurrenceDate = "2026-11-03",
        )
        val now = LocalDateTime.of(2026, 11, 4, 7, 55)

        val schedule = ReminderScheduler.planSchedule(
            entry = null,
            plan = plan,
            now = now,
            pendingSnooze = pending,
        )

        assertEquals(
            "今天这一顿没被顶替，闹钟照旧排今天",
            LocalDateTime.of(2026, 11, 4, 8, 0),
            java.time.Instant.ofEpochMilli(schedule!!.triggerAt!!)
                .atZone(zone).toLocalDateTime(),
        )
    }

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
