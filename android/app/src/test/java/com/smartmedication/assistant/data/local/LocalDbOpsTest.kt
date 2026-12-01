package com.smartmedication.assistant.data.local

import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地库 reducer 的语义。
 *
 * 这些是本地优先最要紧的几条：**id 怎么分配、删计划留不留墓碑、
 * 一天一条记录怎么合、时间怎么补零**。
 */
class LocalDbOpsTest {

    private val medicine = LocalMedicineEntity(name = "阿司匹林", count = 1, note = null)

    @Test
    fun `新建计划分配递增的本地 id`() {
        var db = LocalDb()
        db = LocalDbOps.insertPlan(db, "早间服药", "08:00", listOf(medicine), NOW).db
        db = LocalDbOps.insertPlan(db, "午间服药", "13:00", listOf(medicine), NOW).db

        assertEquals(listOf(1L, 2L), db.plans.map { it.localId })
        assertEquals(3L, db.nextLocalId)
    }

    @Test
    fun `新建计划还回来的 id 就是这一条的 id`() {
        val first = LocalDbOps.insertPlan(LocalDb(), "早间服药", "08:00", listOf(medicine), NOW)
        val second = LocalDbOps.insertPlan(first.db, "午间服药", "13:00", listOf(medicine), NOW)

        assertEquals(1L, first.localId)
        assertEquals(2L, second.localId)
        // 还回来的 id 必须真的指向库里**刚插入的那条**计划。
        val inserted = second.db.plans.single { it.localId == second.localId }
        assertEquals("午间服药", inserted.title)
    }

    @Test
    fun `还回来的 id 不是库里最大的那个`() {
        // 「取库里最大的 id」只是**恰好**相等：`Reconciler` 也在用同一个
        // `nextLocalId` 计数器发号。以后一旦回收 id 或按位置插入，
        // 猜出来的 id 就会静默指向别的计划——新建的计划点开是别的计划。
        val db = LocalDb().copy(
            plans = listOf(
                LocalPlanEntity(localId = 5L, title = "早间服药", time = "08:00"),
            ),
            nextLocalId = 1L,
        )

        val inserted = LocalDbOps.insertPlan(db, "午间服药", "13:00", listOf(medicine), NOW)

        assertEquals("必须是这次分配的 id，不是库里最大的 5", 1L, inserted.localId)
        assertEquals("午间服药", inserted.db.plans.single { it.localId == inserted.localId }.title)
    }

    @Test
    fun `新建的计划是待上传状态`() {
        val db = LocalDbOps.insertPlan(LocalDb(), "早间服药", "08:00", listOf(medicine), NOW).db

        val plan = db.plans.single()
        assertEquals(PlanSyncState.PENDING_CREATE, plan.syncState)
        assertNull("还没推给后端，不该有远端 id", plan.remoteId)
    }

    @Test
    fun `新建计划时时间补零`() {
        val db = LocalDbOps.insertPlan(LocalDb(), "早间服药", "9:00", listOf(medicine), NOW).db

        assertEquals("09:00", db.plans.single().time)
    }

    @Test
    fun `非法时间原样保留，不编一个时间出来`() {
        val db = LocalDbOps.insertPlan(LocalDb(), "早间服药", "", listOf(medicine), NOW).db

        assertEquals("", db.plans.single().time)
    }

    @Test
    fun `改还没同步的计划仍然是待创建`() {
        var db = LocalDbOps.insertPlan(LocalDb(), "早间服药", "08:00", listOf(medicine), NOW).db
        db = LocalDbOps.updatePlan(db, 1L, "早晨服药", "09:00", listOf(medicine), NOW)

        val plan = db.plans.single()
        assertEquals(PlanSyncState.PENDING_CREATE, plan.syncState)
        assertEquals("早晨服药", plan.title)
        assertEquals("09:00", plan.time)
    }

    @Test
    fun `改已经同步过的计划变成待更新`() {
        val db = LocalDb().copy(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    remoteId = 7,
                    title = "早间服药",
                    time = "08:00",
                    medicines = listOf(medicine),
                    syncState = PlanSyncState.SYNCED,
                )
            ),
        )

        val updated = LocalDbOps.updatePlan(db, 1L, "早晨服药", "09:00", listOf(medicine), NOW)

        assertEquals(PlanSyncState.PENDING_UPDATE, updated.plans.single().syncState)
        assertEquals(7, updated.plans.single().remoteId)
    }

    @Test
    fun `删还没同步过的计划直接消失 不留墓碑`() {
        val db = LocalDbOps.insertPlan(LocalDb(), "早间服药", "08:00", listOf(medicine), NOW).db

        val after = LocalDbOps.deletePlan(db, 1L)

        assertTrue("后端从没见过它，不该留墓碑", after.plans.isEmpty())
    }

    @Test
    fun `删已经同步过的计划留墓碑并保留远端 id`() {
        val db = LocalDb().copy(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    remoteId = 7,
                    title = "早间服药",
                    time = "08:00",
                    syncState = PlanSyncState.SYNCED,
                )
            ),
        )

        val after = LocalDbOps.deletePlan(db, 1L)

        val tombstone = after.plans.single()
        assertEquals(PlanSyncState.PENDING_DELETE, tombstone.syncState)
        assertEquals("墓碑必须保留远端 id，否则不知道该删后端哪一条", 7, tombstone.remoteId)
    }

    @Test
    fun `删计划时 还没上传的记录一起扔掉 已经同步的历史留下`() {
        val db = LocalDb().copy(
            plans = listOf(
                LocalPlanEntity(localId = 1L, remoteId = 7, title = "早间", time = "08:00")
            ),
            records = listOf(
                LocalRecordEntity(
                    localId = 10L,
                    planLocalId = 1L,
                    date = "2026-11-14",
                    time = "08:00",
                    syncState = RecordSyncState.PENDING_UPLOAD,
                ),
                LocalRecordEntity(
                    localId = 11L,
                    planLocalId = 1L,
                    date = "2026-11-13",
                    time = "08:00",
                    syncState = RecordSyncState.SYNCED,
                ),
            ),
        )

        val after = LocalDbOps.deletePlan(db, 1L)

        assertEquals(listOf(11L), after.records.map { it.localId })
    }

    @Test
    fun `同一天同一条计划只有一条记录`() {
        var db = LocalDb()
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.PENDING,
                op = RecordOp.SNOOZE,
                delayMinutes = 10,
            ),
        )
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.COMPLETED,
                op = RecordOp.CONFIRM,
            ),
        )

        assertEquals(1, db.records.size)
        val record = db.records.single()
        assertEquals(DoseStatus.COMPLETED, record.status)
        assertEquals(RecordOp.CONFIRM, record.op)
        assertEquals(RecordSyncState.PENDING_UPLOAD, record.syncState)
    }

    @Test
    fun `确认服用改写同一条记录时推延时刻被清掉`() {
        // 稍后提醒把这一顿推到 08:10；老人后来点了「已服用」→
        // 同一条记录被改写，「推迟」这件事就此结束，
        // 首页不该再显示「已推迟 08:10」。
        var db = LocalDb()
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.PENDING,
                op = RecordOp.SNOOZE,
                delayMinutes = 10,
                snoozeUntil = 1_763_000_000_000L,
            ),
        )
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.COMPLETED,
                op = RecordOp.CONFIRM,
            ),
        )

        assertEquals(1, db.records.size)
        assertNull("吃完就没有推延时刻了", db.records.single().snoozeUntil)
    }

    @Test
    fun `二次稍后提醒覆盖上一次的推延时刻`() {
        // 07:55 点「10 分钟后提醒」→ 08:05；08:00 又点一次「10 分钟后提醒」→ 08:10。
        // 第二次的推延时刻是**重新算的绝对时刻**，不是「上一次的 + 10 分钟」。
        var db = LocalDb()
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-12-01",
                time = "08:00",
                status = DoseStatus.PENDING,
                op = RecordOp.SNOOZE,
                delayMinutes = 10,
                snoozeUntil = 1_763_000_000_000L,
            ),
        )
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-12-01",
                time = "08:00",
                status = DoseStatus.PENDING,
                op = RecordOp.SNOOZE,
                delayMinutes = 10,
                snoozeUntil = 1_763_000_600_000L,
            ),
        )

        assertEquals("同一天同一条计划只有一条记录", 1, db.records.size)
        assertEquals(1_763_000_600_000L, db.records.single().snoozeUntil)
        assertEquals(RecordOp.SNOOZE, db.records.single().op)
    }

    @Test
    fun `不同日期的记录互不影响`() {
        var db = LocalDb()
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(localId = 0L, planLocalId = 1L, date = "2026-11-14", time = "08:00"),
        )
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(localId = 0L, planLocalId = 1L, date = "2026-11-15", time = "08:00"),
        )

        assertEquals(2, db.records.size)
    }

    @Test
    fun `覆盖一条已经同步过的记录会重新变成待上传`() {
        val db = LocalDb().copy(
            records = listOf(
                LocalRecordEntity(
                    localId = 10L,
                    planLocalId = 1L,
                    date = "2026-11-15",
                    time = "08:00",
                    syncState = RecordSyncState.SYNCED,
                )
            ),
        )

        val after = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.COMPLETED,
            ),
        )

        assertEquals(1, after.records.size)
        assertEquals(RecordSyncState.PENDING_UPLOAD, after.records.single().syncState)
        assertEquals(10L, after.records.single().localId)
    }

    @Test
    fun `删不存在的计划不会动库`() {
        val db = LocalDbOps.insertPlan(LocalDb(), "早间服药", "08:00", listOf(medicine), NOW).db

        val after = LocalDbOps.deletePlan(db, 999L)

        assertEquals(db, after)
        assertFalse(after.plans.isEmpty())
    }

    @Test
    fun `确认过之后重复确认不会把已核对降级`() {
        // 要和后端的幂等语义对齐：后端「重复 confirm **不覆盖**已有的 verified」。
        // 本地要是降级，本地与远端就会打架。
        var db = LocalDb()
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.COMPLETED,
                op = RecordOp.CONFIRM,
                verified = true,
            ),
        )
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.COMPLETED,
                op = RecordOp.CONFIRM,
                verified = false,
            ),
        )

        assertTrue(
            "核对通过的记录不能被后来的重复确认抹掉",
            db.records.single().verified,
        )
    }

    @Test
    fun `稍后提醒之后确认可以把已核对变成真`() {
        var db = LocalDb()
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.PENDING,
                op = RecordOp.SNOOZE,
                delayMinutes = 10,
            ),
        )
        db = LocalDbOps.upsertRecord(
            db,
            LocalRecordEntity(
                localId = 0L,
                planLocalId = 1L,
                date = "2026-11-15",
                time = "08:00",
                status = DoseStatus.COMPLETED,
                op = RecordOp.CONFIRM,
                verified = true,
            ),
        )

        assertTrue(db.records.single().verified)
    }

    @Test
    fun `新建计划保留外观描述`() {
        val withAppearance = LocalMedicineEntity(
            name = "阿司匹林",
            count = 1,
            note = null,
            appearance = "白色圆形片",
        )

        val db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(withAppearance), NOW,
        ).db

        assertEquals("白色圆形片", db.plans.single().medicines.single().appearance)
    }

    @Test
    fun `只改外观描述也会把已同步的计划标成待更新`() {
        val db = LocalDb().copy(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    remoteId = 7,
                    title = "早间服药",
                    time = "08:00",
                    medicines = listOf(medicine),
                    syncState = PlanSyncState.SYNCED,
                )
            ),
        )

        val updated = LocalDbOps.updatePlan(
            db,
            1L,
            "早间服药",
            "08:00",
            listOf(
                LocalMedicineEntity(
                    name = "阿司匹林",
                    count = 1,
                    note = null,
                    appearance = "白色圆形片",
                )
            ),
            NOW,
        )

        assertEquals(PlanSyncState.PENDING_UPDATE, updated.plans.single().syncState)
        assertEquals("白色圆形片", updated.plans.single().medicines.single().appearance)
    }

    @Test
    fun `新建计划保留重复规则`() {
        val db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(medicine), NOW, weekly(1, 3, 5),
        ).db

        assertEquals(weekly(1, 3, 5), db.plans.single().repeat)
    }

    @Test
    fun `只改时间也不会把重复规则抹回每天`() {
        // 用户只改了一下时间，规则不该被悄悄抹成「每天」。
        var db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(medicine), NOW, weekly(1, 3, 5),
        ).db

        db = LocalDbOps.updatePlan(db, 1L, "早间服药", "09:00", listOf(medicine), NOW)

        assertEquals(weekly(1, 3, 5), db.plans.single().repeat)
    }

    @Test
    fun `改了重复规则就换成新的`() {
        var db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(medicine), NOW, weekly(1, 3, 5),
        ).db

        db = LocalDbOps.updatePlan(
            db,
            1L,
            "早间服药",
            "08:00",
            listOf(medicine),
            NOW,
            RepeatRule(),
        )

        assertEquals(RepeatRule(), db.plans.single().repeat)
    }

    // ---------- 排闹钟用的快照 ----------

    /**
     * 快照必须带上重复规则。
     *
     * ⚠️ 漏了它，每周的计划会**天天响**——本地库是闹钟的调度输入，
     * 重复规则不在快照里，闹钟就不知道下一次该排哪天。
     */
    @Test
    fun `排闹钟的快照带上重复规则`() {
        val rule = weekly(1, 3, 5).copy(startDate = "2026-11-01", endDate = "2026-12-05")
        val db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(medicine), NOW, rule,
        ).db

        val snapshot = toAlarmSnapshots(db.plans).single()

        assertEquals(rule, snapshot.repeat)
        assertEquals(rule.key(), snapshot.repeat.key())
    }

    @Test
    fun `没设重复规则时快照是每天`() {
        val db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(medicine), NOW,
        ).db

        assertEquals(RepeatRule(), toAlarmSnapshots(db.plans).single().repeat)
    }

    @Test
    fun `待删除的计划不进快照`() {
        val db = LocalDbOps.insertPlan(
            LocalDb(), "早间服药", "08:00", listOf(medicine), NOW,
        ).db
        // 还没推上去的计划删掉就是真删（墓碑只留给已同步过的）。
        val deleted = LocalDbOps.deletePlan(db, 1L)

        assertTrue(toAlarmSnapshots(deleted.plans).isEmpty())
    }

    companion object {
        private const val NOW = 1_762_000_000_000L

        /** 每周一三五（ISO 编号：1 = 周一 … 7 = 周日）。 */
        private fun weekly(vararg days: Int) = RepeatRule(
            type = RepeatType.WEEKLY,
            daysOfWeek = days.toSet(),
        )
    }
}
