package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * 服药记录的**索引**。
 *
 * ## 为什么要有它
 *
 * 首页每 30 秒要重算一次「今天该吃哪些药、下一顿是哪一顿」。
 * 原来每次重算都要**按计划逐条扫全量记录**：
 *
 * - `TodayPlanner.statusOf` 对每条计划 `filter` 一遍全部记录；
 * - `DoseTiming.of` 又对每条计划 `filter` 一遍全部记录；
 * - 而 `statusOf` 与 `DoseTiming.of` 在一轮重算里被调用**好几遍**
 *   （`nextDose` 一遍、`todayEntries` 一遍、卡片的时刻再一遍）。
 *
 * 10 条计划 × 1000 条记录 × 好几遍 ≈ 几万次扫描，**而且在主线程上**
 * （`stateIn(viewModelScope)` = Main.immediate）。
 *
 * 建一次索引，之后每条计划都是 O(1) 查表：总代价 O(记录数 + 计划数)。
 *
 * ## 它不改变任何判定
 *
 * 索引只是把「找记录」这件事从「每次扫一遍」变成「查一次表」——
 * **判定的规则一个字没动**（见 [TodayPlanner] 与 [DoseTiming] 的注释）。
 */
class DoseRecordIndex(records: List<LocalDoseRecord>) {

    /**
     * (计划 id, 日期) → 记录。
     *
     * 用来答「这条计划今天有哪些记录」。
     */
    private val byPlanAndDate: Map<Pair<Long, String>, List<LocalDoseRecord>> =
        records.groupBy { it.planLocalId to it.date }

    /**
     * (日期, 名称快照) → 记录。
     *
     * 只收「挂不到具体计划上」的记录（`UNKNOWN_PLAN_LOCAL_ID`）——
     * 那是别的设备上传的记录（`/records` 不带 `plan_id`），
     * 本机只能按**名称快照**反查。
     */
    private val byDateAndTitle: Map<Pair<String, String?>, List<LocalDoseRecord>> =
        records
            .filter { it.planLocalId == UNKNOWN_PLAN_LOCAL_ID }
            .groupBy { it.date to it.titleSnapshot }

    /**
     * 计划 id → 该计划的全部记录。
     *
     * 用来答「这条计划有没有被推迟过、推到几点」。
     */
    private val byPlan: Map<Long, List<LocalDoseRecord>> =
        records.groupBy { it.planLocalId }

    /** 这条计划今天的记录。 */
    fun recordsOf(plan: LocalPlan, date: String): List<LocalDoseRecord> =
        byPlanAndDate[plan.localId to date].orEmpty()

    /**
     * 今天这条计划的记录（找不到时按**名称快照**兜底）。
     *
     * ⚠️ 兜底只查「挂不到计划上」的记录（别的设备上传的）——
     * 本机自己的记录一定挂在计划上，不需要按名字找。
     */
    fun recordsOfWithFallback(plan: LocalPlan, date: String): List<LocalDoseRecord> {
        val own = recordsOf(plan, date)
        if (own.isNotEmpty()) return own
        if (plan.title.isBlank()) return emptyList()
        return byDateAndTitle[date to plan.title].orEmpty()
    }

    /** 这条计划的所有记录（判断推延时用）。 */
    fun allRecordsOf(plan: LocalPlan): List<LocalDoseRecord> =
        byPlan[plan.localId].orEmpty()
}

/**
 * 索引版的判定：**结果必须符合写死的期望**。
 *
 * ⚠️ 为什么不是「索引版 vs 列表版」逐条对比：
 * 列表版现在也是「建索引再委托」——两条路径走**同一份代码**，
 * 对比它们等于自己跟自己比，永远相等，证明不了任何事。
 *
 * 真正证明正确性的是 [TodayPlannerTest] 与 [DoseTimingTest] 里那几十条
 * **写死的期望值**（每条都是一个具体场景的具体答案，不是跟谁对比）。
 * 那些用例在这次改造前后都必须全绿——判定规则一个字没动。
 */
class DoseRecordIndexTest {

    private fun plan(
        localId: Long,
        title: String = "早间服药",
        time: String = "08:00",
    ) = LocalPlan(
        localId = localId,
        remoteId = null,
        title = title,
        time = time,
        medicines = emptyList(),
    )

    private fun record(
        localId: Long,
        planLocalId: Long,
        title: String? = "早间服药",
        date: String = "2026-12-01",
        time: String = "08:00",
        status: DoseStatus = DoseStatus.COMPLETED,
        snoozeUntil: Long? = null,
    ) = LocalDoseRecord(
        localId = localId,
        planLocalId = planLocalId,
        titleSnapshot = title,
        date = date,
        time = time,
        status = status,
        snoozeUntil = snoozeUntil,
    )

    @Test
    fun `索引版给出正确的今日列表`() {
        val plans = listOf(
            plan(1L, "早间服药", "08:00"),
            plan(2L, "午间服药", "13:00"),
            plan(3L, "晚间服药", "20:00"),
        )
        val records = listOf(
            // 计划 1 今天已完成
            record(10L, 1L, "早间服药", status = DoseStatus.COMPLETED),
            // 计划 2 有一条待完成的稍后提醒
            record(11L, 2L, "午间服药", time = "13:00", status = DoseStatus.PENDING),
            // 别的设备上传的记录（挂不到计划上）——按名称快照兜底
            record(12L, UNKNOWN_PLAN_LOCAL_ID, "晚间服药", time = "20:00"),
        )
        val now = LocalDateTime.of(2026, 12, 1, 8, 30)

        val entries = TodayPlanner.todayEntries(plans, DoseRecordIndex(records), now)

        assertEquals(3, entries.size)
        assertEquals("早间服药", entries[0].title)
        assertEquals(DoseStatus.COMPLETED, entries[0].status)
        assertEquals("午间服药", entries[1].title)
        assertEquals(DoseStatus.PENDING, entries[1].status)
        // 别的设备上传的记录：按名称快照认到了「晚间服药」
        assertEquals(DoseStatus.COMPLETED, entries[2].status)
    }

    @Test
    fun `索引版给出正确的下一顿`() {
        val plans = listOf(
            plan(1L, "早间服药", "08:00"),
            plan(2L, "午间服药", "13:00"),
        )
        val records = listOf(
            record(10L, 1L, "早间服药", status = DoseStatus.COMPLETED),
        )
        val now = LocalDateTime.of(2026, 12, 1, 8, 30)

        val next = TodayPlanner.nextDose(plans, DoseRecordIndex(records), now)

        // 早间已完成 → 下一顿是午间。
        assertEquals("午间服药", next?.title)
    }

    @Test
    fun `索引版给出正确的状态`() {
        val p = plan(1L)
        val records = listOf(
            record(10L, 1L, status = DoseStatus.COMPLETED),
        )
        val now = LocalDateTime.of(2026, 12, 1, 8, 30)

        assertEquals(
            DoseStatus.COMPLETED,
            TodayPlanner.statusOf(p, DoseRecordIndex(records), now),
        )
    }

    @Test
    fun `索引版给出正确的推延时刻`() {
        val p = plan(1L)
        val snoozed = record(
            10L, 1L,
            status = DoseStatus.PENDING,
            snoozeUntil = LocalDateTime.of(2026, 12, 1, 8, 10)
                .atZone(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli(),
        )
        val date = java.time.LocalDate.of(2026, 12, 1)

        val timing = DoseTiming.of(p, DoseRecordIndex(listOf(snoozed)), date)

        assertTrue("应该认出被推迟过", timing.delayed)
        assertEquals("08:10", timing.effectiveTime)
    }

    @Test
    fun `建索引只扫一遍记录`() {
        // 1000 条记录、10 条计划。
        // 建索引：扫 3 遍（三个 groupBy）→ 3000。
        // 之后每条计划都是 O(1) 查表：不再扫记录。
        val records = (1..1000).map { i ->
            record(
                localId = i.toLong(),
                planLocalId = (i % 10 + 1).toLong(),
                title = "计划 ${i % 10 + 1}",
            )
        }
        val plans = (1..10).map { plan(it.toLong(), "计划 $it") }
        val now = LocalDateTime.of(2026, 12, 1, 8, 30)

        val counting = CountingList(records)
        val index = DoseRecordIndex(counting)
        val afterBuild = counting.scanned

        TodayPlanner.todayEntries(plans, index, now)
        val afterUse = counting.scanned

        assertEquals(
            "建索引扫一遍记录就够（三个 groupBy = 3 遍）",
            3_000,
            afterBuild,
        )
        assertEquals(
            "建完索引之后不该再扫记录——查表是 O(1) 的",
            afterBuild,
            afterUse,
        )
    }

    /**
     * 一个会**数遍历次数**的列表。
     *
     * ⚠️ 数次数而不是数时间：墙钟时间受机器与 JIT 影响，
     * 「扫了多少个元素」是确定的。
     */
    private class CountingList<T>(private val items: List<T>) : List<T> by items {
        var scanned = 0
            private set

        override fun iterator(): Iterator<T> = object : Iterator<T> {
            private val delegate = items.iterator()
            override fun hasNext() = delegate.hasNext()
            override fun next(): T {
                scanned += 1
                return delegate.next()
            }
        }
    }
}
