package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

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
    ) = LocalPlan(
        localId = localId,
        title = title,
        time = time,
        medicines = emptyList(),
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

    private fun at(hour: Int, minute: Int, second: Int = 0) =
        LocalDateTime.of(2026, 11, 15, hour, minute, second)

    companion object {
        private const val TODAY = "2026-11-15"
    }
}
