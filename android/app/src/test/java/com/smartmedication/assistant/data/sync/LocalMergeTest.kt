package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalDb
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 同步结果的**增量**写回。
 *
 * 这一组用例盯的是最要命的一条：**同步期间用户的操作不能被抹掉**。
 *
 * 一轮同步要拉 N 次网络请求，这期间用户完全可能又改了计划、又点了「已服用」。
 * 整表覆盖会让新建的计划凭空消失、刚点的「已服用」跳回「待完成」，
 * 而且那条记录再也不会上传——老人会以为药没吃，再吃一次。
 */
class LocalMergeTest {

    private fun plan(
        localId: Long,
        remoteId: Int? = 7,
        title: String = "早间服药",
        syncState: PlanSyncState = PlanSyncState.SYNCED,
    ) = LocalPlanEntity(
        localId = localId,
        remoteId = remoteId,
        title = title,
        time = "08:00",
        syncState = syncState,
    )

    private fun record(
        localId: Long,
        planLocalId: Long = 1L,
        title: String? = "早间服药",
        syncState: RecordSyncState = RecordSyncState.PENDING_UPLOAD,
    ) = LocalRecordEntity(
        localId = localId,
        planLocalId = planLocalId,
        titleSnapshot = title,
        date = "2026-11-15",
        time = "08:00",
        status = DoseStatus.COMPLETED,
        syncState = syncState,
    )

    // ---------- 计划 ----------

    @Test
    fun `同步期间用户新建的计划不会被抹掉`() {
        // 第 1 步读到快照：只有 plan 1
        val snapshot = listOf(plan(1L))
        // 对账结果：还是只有 plan 1
        val computed = listOf(plan(1L))
        // 但用户在这期间新建了 plan 2（当前库里有两个）
        val current = LocalDb(
            plans = listOf(plan(1L), plan(2L, remoteId = null, syncState = PlanSyncState.PENDING_CREATE)),
            nextLocalId = 3L,
        )

        val merged = LocalMerge.mergePlans(current, snapshot, computed)

        assertEquals("用户新建的计划不能被同步抹掉", 2, merged.plans.size)
        assertTrue(merged.plans.any { it.localId == 2L })
    }

    @Test
    fun `同步期间用户改的计划保留用户的版本`() {
        val snapshot = listOf(plan(1L, title = "旧名字"))
        val computed = listOf(plan(1L, title = "对账算出来的名字"))
        val current = LocalDb(
            plans = listOf(plan(1L, title = "用户刚改的名字")),
            nextLocalId = 2L,
        )

        val merged = LocalMerge.mergePlans(current, snapshot, computed)

        assertEquals("用户刚改的名字", merged.plans.single().title)
    }

    @Test
    fun `没被用户改过的行用对账结果`() {
        val snapshot = listOf(plan(1L, syncState = PlanSyncState.PENDING_UPDATE))
        val computed = listOf(plan(1L, syncState = PlanSyncState.SYNCED))
        val current = LocalDb(
            plans = listOf(plan(1L, syncState = PlanSyncState.PENDING_UPDATE)),
            nextLocalId = 2L,
        )

        val merged = LocalMerge.mergePlans(current, snapshot, computed)

        assertEquals(PlanSyncState.SYNCED, merged.plans.single().syncState)
    }

    @Test
    fun `同步期间用户删掉的计划不会被加回来`() {
        val snapshot = listOf(plan(1L))
        val computed = listOf(plan(1L))
        val current = LocalDb(plans = emptyList(), nextLocalId = 2L)

        val merged = LocalMerge.mergePlans(current, snapshot, computed)

        assertTrue("用户删掉的计划不能被同步加回来", merged.plans.isEmpty())
    }

    @Test
    fun `导入的计划会被加进来`() {
        val snapshot = listOf(plan(1L))
        val computed = listOf(plan(1L), plan(9L, remoteId = 99))
        val current = LocalDb(plans = listOf(plan(1L)), nextLocalId = 2L)

        val merged = LocalMerge.mergePlans(current, snapshot, computed, nextLocalId = 10L)

        assertEquals(2, merged.plans.size)
        assertEquals(10L, merged.nextLocalId)
    }

    @Test
    fun `nextLocalId 只增不减`() {
        val current = LocalDb(nextLocalId = 50L)

        val merged = LocalMerge.mergePlans(current, emptyList(), emptyList(), nextLocalId = 10L)

        assertEquals("nextLocalId 不能被回退，否则会复用旧 id", 50L, merged.nextLocalId)
    }

    // ---------- 记录 ----------

    @Test
    fun `同步期间新点的已服用不会被抹掉`() {
        val snapshot = listOf(record(10L))
        val computed = listOf(record(10L))
        val current = LocalDb(
            records = listOf(record(10L), record(11L)),
            nextLocalId = 12L,
        )

        val merged = LocalMerge.mergeRecords(current, snapshot, computed)

        assertEquals("用户刚点的已服用不能被同步抹掉", 2, merged.records.size)
        assertTrue(merged.records.any { it.localId == 11L })
    }

    @Test
    fun `同步期间用户改的记录保留用户的版本`() {
        val snapshot = listOf(record(10L, title = "旧名字"))
        val computed = listOf(record(10L, title = "对账算出来的名字"))
        val current = LocalDb(
            records = listOf(record(10L, title = "用户刚改的名字")),
            nextLocalId = 11L,
        )

        val merged = LocalMerge.mergeRecords(current, snapshot, computed)

        assertEquals("用户刚改的名字", merged.records.single().titleSnapshot)
    }
}
