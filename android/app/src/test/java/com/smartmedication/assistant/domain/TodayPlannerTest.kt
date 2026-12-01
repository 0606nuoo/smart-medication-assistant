package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 客户端挑"下一顿"的规则。
 *
 * 这些规则必须与后端 `backend/main.py::get_today_plans` **逐条对齐**——
 * 两边算出来的不一样，老人看到的界面就会和通知对不上。
 */
class TodayPlannerTest {

    private fun plan(
        localId: Long,
        title: String = "服药",
        time: String = "08:00",
        repeat: RepeatRule = RepeatRule(),
    ) = LocalPlan(
        localId = localId,
        title = title,
        time = time,
        medicines = emptyList(),
        repeat = repeat,
    )

    private fun record(
        planLocalId: Long,
        date: String,
        time: String,
        status: DoseStatus = DoseStatus.COMPLETED,
        title: String = "服药",
    ) = LocalDoseRecord(
        localId = planLocalId * 100,
        planLocalId = planLocalId,
        titleSnapshot = title,
        date = date,
        time = time,
        status = status,
    )

    /** 稍后提醒留下的记录：推到 [target] 那一刻。 */
    private fun snoozeRecord(
        planLocalId: Long,
        date: String,
        time: String,
        target: LocalDateTime,
        status: DoseStatus = DoseStatus.PENDING,
    ) = LocalDoseRecord(
        localId = planLocalId * 100 + 7,
        planLocalId = planLocalId,
        titleSnapshot = "服药",
        date = date,
        time = time,
        status = status,
        delayMinutes = 10,
        snoozeUntil = target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )

    @Test
    fun `挑时间最早但还没到的那一顿`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "13:00"), plan(3, "晚", "20:00"))

        val next = TodayPlanner.nextDose(plans, emptyList(), at(11, 0))

        assertEquals(2L, next?.localId)
    }

    @Test
    fun `当前这一分钟仍算今天`() {
        val plans = listOf(plan(1, "早", "08:00"))

        // 08:00:30 —— 后端用 row["time"] >= current_time 挑，这一分钟仍算今天。
        val next = TodayPlanner.nextDose(plans, emptyList(), at(8, 0, second = 30))

        assertEquals(1L, next?.localId)
    }

    @Test
    fun `已经吃过的计划不参与挑下一顿`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "13:00"))
        val records = listOf(record(1, TODAY, "08:00"))

        val next = TodayPlanner.nextDose(plans, records, at(9, 0))

        assertEquals(2L, next?.localId)
    }

    @Test
    fun `延迟完成的也算吃过了`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "13:00"))
        val records = listOf(record(1, TODAY, "08:00", DoseStatus.DELAYED))

        val next = TodayPlanner.nextDose(plans, records, at(9, 0))

        assertEquals(2L, next?.localId)
    }

    @Test
    fun `今天的都吃过了就没有下一顿了`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "13:00"))
        val records = listOf(
            record(1, TODAY, "08:00"),
            record(2, TODAY, "13:00"),
        )

        // 后端：unfinished 为空时 next_plan 就是 null（不是回选已完成的）。
        val next = TodayPlanner.nextDose(plans, records, at(21, 0))

        assertNull(next)
    }

    @Test
    fun `还有一顿没吃但已经过了时间 回选最早的那顿`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "13:00"))
        val records = listOf(record(2, TODAY, "13:00"))

        // 后端：没有 time >= current_time 的未完成计划时，回选 unfinished[0]。
        val next = TodayPlanner.nextDose(plans, records, at(21, 0))

        assertEquals(1L, next?.localId)
    }

    @Test
    fun `都过了时间但还没吃 回选最早的那顿`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "13:00"))

        val next = TodayPlanner.nextDose(plans, emptyList(), at(21, 0))

        assertEquals(1L, next?.localId)
    }

    @Test
    fun `一条计划都没有时没有下一顿`() {
        assertNull(TodayPlanner.nextDose(emptyList(), emptyList(), at(9, 0)))
    }

    @Test
    fun `按时间与计划 id 排序`() {
        val plans = listOf(plan(2, time = "08:00"), plan(1, time = "08:00"))

        val entries = TodayPlanner.todayEntries(plans, emptyList(), at(7, 0))

        assertEquals(listOf(1L, 2L), entries.map { it.planLocalId })
    }

    @Test
    fun `今天没有记录就是待完成`() {
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            emptyList(),
            at(7, 0),
        )

        assertEquals(DoseStatus.PENDING, entries.single().status)
    }

    @Test
    fun `今天的记录决定状态`() {
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            listOf(record(1, TODAY, "08:00", DoseStatus.COMPLETED)),
            at(7, 0),
        )

        assertEquals(DoseStatus.COMPLETED, entries.single().status)
    }

    @Test
    fun `昨天的不算今天的`() {
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            listOf(record(1, "2026-11-14", "08:00", DoseStatus.COMPLETED)),
            at(7, 0),
        )

        assertEquals(DoseStatus.PENDING, entries.single().status)
    }

    @Test
    fun `别的设备上传的记录 按名称快照也能认出来`() {
        // /records 不带 plan_id：导入的记录挂不上本地计划（planLocalId = 哨兵值）。
        // 认不出来的话，已经吃过的药会被算进"下一顿"——老人会再吃一次。
        val plans = listOf(plan(1, "早间服药", "08:00"))
        val records = listOf(
            record(
                planLocalId = UNKNOWN_PLAN_LOCAL_ID,
                date = TODAY,
                time = "08:00",
                status = DoseStatus.COMPLETED,
                title = "早间服药",
            )
        )

        val next = TodayPlanner.nextDose(plans, records, at(9, 0))

        assertNull("已经吃过了，不该再算进下一顿", next)
    }

    @Test
    fun `当天有多条记录时取最后一条`() {
        // 后端是"后写入的记录覆盖之前的状态"。
        val plans = listOf(plan(1, "早间服药", "08:00"))
        val records = listOf(
            record(1, TODAY, "08:00", DoseStatus.PENDING),
            record(1, TODAY, "08:00", DoseStatus.COMPLETED),
        )

        val entries = TodayPlanner.todayEntries(plans, records, at(9, 0))

        assertEquals(DoseStatus.COMPLETED, entries.single().status)
    }

    // ---------- 漏服判定（过了计划时刻 + 宽限期还没确认 → 待确认） ----------

    @Test
    fun `过了计划时刻加宽限期且没有记录就是待确认`() {
        // 08:00 的那一顿，09:30 还没确认 → 漏服。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            emptyList(),
            at(9, 30),
        )

        assertEquals(DoseStatus.UNCONFIRMED, entries.single().status)
    }

    @Test
    fun `还没到宽限期就是待完成`() {
        // 08:00 的那一顿，08:59 还没到一小时 → 还不能说漏吃。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            emptyList(),
            at(8, 59),
        )

        assertEquals(DoseStatus.PENDING, entries.single().status)
    }

    @Test
    fun `snooze留下的待完成记录过了宽限期也算漏服`() {
        // "没吃"有两种：一条记录都没有，或者只有 snooze 留下的待完成记录。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            listOf(record(1, TODAY, "08:00", DoseStatus.PENDING)),
            at(9, 30),
        )

        assertEquals(DoseStatus.UNCONFIRMED, entries.single().status)
    }

    @Test
    fun `已有已完成记录不管过了多久都是已完成`() {
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            listOf(record(1, TODAY, "08:00", DoseStatus.COMPLETED)),
            at(21, 0),
        )

        assertEquals(DoseStatus.COMPLETED, entries.single().status)
    }

    @Test
    fun `已有延迟完成记录就是延迟完成`() {
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            listOf(record(1, TODAY, "08:00", DoseStatus.DELAYED)),
            at(21, 0),
        )

        assertEquals(DoseStatus.DELAYED, entries.single().status)
    }

    @Test
    fun `正好卡在宽限期的那一分钟就是待确认`() {
        // 08:00 + 60 分钟 = 09:00：这一整分钟都算漏服（边界含端点）。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            emptyList(),
            at(9, 0),
        )

        assertEquals(DoseStatus.UNCONFIRMED, entries.single().status)
    }

    @Test
    fun `跨零点不误判 计划在次日还没到点`() {
        // 计划 23:50、现在是**次日** 00:50：拿裸 HH:mm 去比会误判成漏服，
        // 而这一顿在次日根本没到点。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "晚", "23:50")),
            emptyList(),
            nextDayAt(0, 50),
        )

        assertEquals(DoseStatus.PENDING, entries.single().status)
    }

    @Test
    fun `非法时间不判漏服`() {
        // 时间不合法 → 压根排不了闹钟，也就无从漏服。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "")),
            emptyList(),
            at(21, 0),
        )

        assertEquals(DoseStatus.PENDING, entries.single().status)
    }

    @Test
    fun `老数据里没补零的时间按补零后的时刻算`() {
        // "9:00" 会被 TimeFormat 规范成 "09:00"——它不是非法时间，
        // 闹钟也照排（见 ReminderScheduler），所以照 "09:00" 判漏服。
        val before = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "9:00")),
            emptyList(),
            at(8, 30),
        )
        val after = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "9:00")),
            emptyList(),
            at(10, 0),
        )

        assertEquals(DoseStatus.PENDING, before.single().status)
        assertEquals(DoseStatus.UNCONFIRMED, after.single().status)
    }

    @Test
    fun `漏服的那一顿仍能被回选为下一顿`() {
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "晚", "20:00"))

        // 早的那顿漏服了，晚的那顿还没到点 → 挑晚的。
        val next = TodayPlanner.nextDose(plans, emptyList(), at(19, 0))
        assertEquals(2L, next?.localId)

        // 晚的那顿也过了点 → 回选最早的那顿（漏服的那顿）。
        // 漏吃药的时候界面要显示"该吃的那顿"，不是"今天没有"。
        val after = TodayPlanner.nextDose(plans, emptyList(), at(21, 30))
        assertEquals(1L, after?.localId)
    }

    // ---------- 重复规则：今天不是服药日就不该出现 ----------

    // 今天的测试日期 2026-11-15 是**周日**（ISO 星期 7）。

    @Test
    fun `非服药日不进今天的列表`() {
        // 「每周一三五」在周日不吃。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00", repeat = weekly(1, 3, 5))),
            emptyList(),
            at(7, 0),
        )

        assertTrue("今天不是服药日，就不该出现在今天的列表里", entries.isEmpty())
    }

    @Test
    fun `今天该吃的照旧进列表`() {
        // 「每周日」在周日要吃。
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00", repeat = weekly(7))),
            emptyList(),
            at(7, 0),
        )

        assertEquals(listOf(1L), entries.map { it.planLocalId })
    }

    @Test
    fun `非服药日不进下一顿`() {
        val plans = listOf(
            plan(1, "早", "08:00", repeat = weekly(1, 3, 5)),
            plan(2, "晚", "20:00"),
        )

        val next = TodayPlanner.nextDose(plans, emptyList(), at(19, 0))

        assertEquals(2L, next?.localId)
    }

    @Test
    fun `今天只有非服药日的计划时没有下一顿`() {
        val plans = listOf(plan(1, "早", "08:00", repeat = weekly(1, 3, 5)))

        assertNull(TodayPlanner.nextDose(plans, emptyList(), at(7, 0)))
    }

    @Test
    fun `非服药日不判漏服`() {
        // ⚠️ 护栏必须加在 statusOf 入口：提醒页直接调它，不经过列表的过滤。
        // 今天不吃 → 不是「今天还没吃药」，不能显示「待确认」。
        val status = TodayPlanner.statusOf(
            plan(1, "早", "08:00", repeat = weekly(1, 3, 5)),
            emptyList(),
            at(21, 0),
        )

        assertEquals(DoseStatus.PENDING, status)
    }

    @Test
    fun `今天该吃的照旧判漏服`() {
        val status = TodayPlanner.statusOf(
            plan(1, "早", "08:00", repeat = weekly(7)),
            emptyList(),
            at(9, 30),
        )

        assertEquals(DoseStatus.UNCONFIRMED, status)
    }

    @Test
    fun `每 N 天的计划在相位之外不进列表`() {
        // 锚点 2026-11-13、每 2 天 → 11-13 / 11-15 是服药日，11-14 不是。
        val rule = RepeatRule(
            type = RepeatType.INTERVAL,
            intervalDays = 2,
            startDate = "2026-11-13",
        )

        assertEquals(
            listOf(1L),
            TodayPlanner.todayEntries(
                listOf(plan(1, "早", "08:00", repeat = rule)),
                emptyList(),
                at(7, 0),
            ).map { it.planLocalId },
        )
    }

    // ---------- 稍后提醒：这一顿的时刻被推走了 ----------

    /**
     * 老人点了「10 分钟后提醒」之后，这一顿的真实时刻就变了。
     *
     * 列表、卡片、闸门、漏服判定**全都得用同一个时刻**，
     * 否则界面说 08:00、闹钟 08:10 响、状态在 09:00 就报「待确认」。
     */
    @Test
    fun `推延之后这一顿显示推延的时刻`() {
        val entries = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            listOf(snoozeRecord(1, TODAY, "08:00", at(8, 10))),
            at(8, 0),
        )

        val entry = entries.single()
        assertEquals("原定时刻不变", "08:00", entry.time)
        assertEquals("推延后的时刻要单独给出来", "08:10", entry.delayedTime)
    }

    @Test
    fun `推延之后按推延的时刻排序`() {
        // 08:00 那一顿推到 08:10，08:05 那一顿不动 →
        // 列表顺序应该按 08:05、08:10 排（界面上显示的也是这两个时刻）。
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "08:05"))
        val records = listOf(snoozeRecord(1, TODAY, "08:00", at(8, 10)))

        val entries = TodayPlanner.todayEntries(plans, records, at(8, 0))

        assertEquals(listOf(2L, 1L), entries.map { it.planLocalId })
    }

    @Test
    fun `推延之后下一顿按推延的时刻挑`() {
        // 08:12 时：08:05 那一顿已经过了，08:00 那一顿推到 08:10 也过了 →
        // 回选**生效时刻最早**的那一顿（08:05），而不是原定时刻最早的（08:00）。
        val plans = listOf(plan(1, "早", "08:00"), plan(2, "午", "08:05"))
        val records = listOf(snoozeRecord(1, TODAY, "08:00", at(8, 10)))

        val next = TodayPlanner.nextDose(plans, records, at(8, 12))

        assertEquals(2L, next?.localId)
    }

    @Test
    fun `推延之后漏服从推延的时刻起算`() {
        val records = listOf(snoozeRecord(1, TODAY, "08:00", at(8, 10)))

        // 08:00 + 60 分钟 = 09:00 就报「待确认」的话，
        // 08:10 的提醒**还没响**就说漏服——那时候药还没提醒呢。
        val before = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            records,
            at(9, 0),
        )
        assertEquals(DoseStatus.PENDING, before.single().status)

        // 08:10 + 60 分钟 = 09:10：这一整分钟才算漏服。
        val after = TodayPlanner.todayEntries(
            listOf(plan(1, "早", "08:00")),
            records,
            at(9, 10),
        )
        assertEquals(DoseStatus.UNCONFIRMED, after.single().status)
    }

    private fun at(hour: Int, minute: Int, second: Int = 0) =
        LocalDateTime.of(2026, 11, 15, hour, minute, second)

    private fun nextDayAt(hour: Int, minute: Int, second: Int = 0) =
        LocalDateTime.of(2026, 11, 16, hour, minute, second)

    companion object {
        private const val TODAY = "2026-11-15"

        /** 每周指定的星期（ISO 编号：1 = 周一 … 7 = 周日）。 */
        private fun weekly(vararg days: Int) = RepeatRule(
            type = RepeatType.WEEKLY,
            daysOfWeek = days.toSet(),
        )
    }
}
