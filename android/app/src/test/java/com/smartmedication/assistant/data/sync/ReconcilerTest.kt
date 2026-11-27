package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对账的规则表，逐条钉住。
 *
 * 本地是权威，远端是镜像——这套规则决定了两台设备同时改一个计划时会发生什么，
 * 也决定了崩溃窗口里会不会建出重复的计划。
 */
class ReconcilerTest {

    private val medicine = LocalMedicineEntity("阿司匹林", 1, null)

    private fun localPlan(
        localId: Long = 1L,
        remoteId: Int? = null,
        title: String = "早间服药",
        time: String = "08:00",
        syncState: PlanSyncState = PlanSyncState.PENDING_CREATE,
        medicines: List<LocalMedicineEntity> = listOf(medicine),
    ) = LocalPlanEntity(
        localId = localId,
        remoteId = remoteId,
        title = title,
        time = time,
        medicines = medicines,
        syncState = syncState,
    )

    private fun remotePlan(
        remoteId: Int = 7,
        title: String = "早间服药",
        time: String = "08:00",
        medicines: List<LocalMedicineEntity> = listOf(medicine),
    ) = RemotePlanSnapshot(remoteId, title, time, medicines)

    // ---------- 计划 ----------

    @Test
    fun `本地还没推上去的计划要创建`() {
        val result = Reconciler.reconcile(listOf(localPlan()), emptyList())

        assertEquals(1, result.ops.size)
        val op = result.ops.single()
        assertTrue(op is PlanOp.Create)
        assertEquals(1L, op.localId)
    }

    @Test
    fun `本地改过的计划要更新`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.PENDING_UPDATE)),
            listOf(remotePlan()),
        )

        val op = result.ops.single()
        assertTrue(op is PlanOp.Update)
        assertEquals(7, (op as PlanOp.Update).remoteId)
    }

    @Test
    fun `删掉的计划要删远端`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.PENDING_DELETE)),
            listOf(remotePlan()),
        )

        val op = result.ops.single()
        assertTrue(op is PlanOp.Delete)
        assertEquals(7, (op as PlanOp.Delete).remoteId)
    }

    @Test
    fun `远端已经没有这条计划 本地行改成待创建 远端 id 作废`() {
        // 远端 id 留着的话，下一轮还是判成"远端没有"，
        // 而 PUT /plans/{旧id} 会一直失败——同步就永久卡住了。
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.SYNCED)),
            emptyList(),
        )

        val row = result.plans.single()
        assertEquals(PlanSyncState.PENDING_CREATE, row.syncState)
        assertNull("远端 id 要作废，否则改不动也删不掉", row.remoteId)
        assertTrue(result.ops.single() is PlanOp.Create)
    }

    @Test
    fun `认领不抢已经被别的本地行占用的远端 id`() {
        // 本地 P1 已经占了 remoteId=7；新建的 P2 内容与远端那条一样。
        // 抢了 remoteId=7 的话，两条本地计划共用一个远端计划——
        // 改一条会改到另一条，删一条会把另一条的远端也删掉。
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(
                localPlan(localId = 1L, remoteId = 7, syncState = PlanSyncState.SYNCED),
                localPlan(localId = 2L, remoteId = null, syncState = PlanSyncState.PENDING_CREATE),
            ),
            listOf(remotePlan(remoteId = 7)),
        )

        assertEquals(7, adopted[0].remoteId)
        assertNull("remoteId=7 已被占用，不能被认领", adopted[1].remoteId)
    }

    @Test
    fun `本地和远端一样就什么都不做`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.SYNCED)),
            listOf(remotePlan()),
        )

        assertTrue(result.ops.isEmpty())
    }

    @Test
    fun `远端独有的计划要导入`() {
        val result = Reconciler.reconcile(
            emptyList(),
            listOf(remotePlan(remoteId = 7, title = "晚间服药")),
            nextLocalId = 5L,
        )

        assertEquals(1, result.plans.size)
        val imported = result.plans.single()
        assertEquals(5L, imported.localId)
        assertEquals(7, imported.remoteId)
        assertEquals(PlanSyncState.SYNCED, imported.syncState)
        assertEquals(listOf(5L), result.importedPlanIds)
    }

    @Test
    fun `本地赢的时候 远端改了就把本地标成待更新`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.SYNCED, title = "本地写的")),
            listOf(remotePlan(title = "远端写的")),
            policy = ConflictPolicy.LOCAL_WINS,
        )

        assertEquals(PlanSyncState.PENDING_UPDATE, result.plans.single().syncState)
        assertEquals("本地写的", result.plans.single().title)
        assertTrue(result.ops.single() is PlanOp.Update)
    }

    @Test
    fun `远端赢的时候 用远端覆盖本地`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.SYNCED, title = "本地写的")),
            listOf(remotePlan(title = "远端写的")),
            policy = ConflictPolicy.REMOTE_WINS,
        )

        assertEquals(PlanSyncState.SYNCED, result.plans.single().syncState)
        assertEquals("远端写的", result.plans.single().title)
        assertTrue(result.ops.isEmpty())
    }

    @Test
    fun `待同步的本地行永远不被远端覆盖`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.PENDING_UPDATE, title = "本地写的")),
            listOf(remotePlan(title = "远端写的")),
            policy = ConflictPolicy.REMOTE_WINS,
        )

        assertEquals("本地写的", result.plans.single().title)
        assertEquals(PlanSyncState.PENDING_UPDATE, result.plans.single().syncState)
    }

    @Test
    fun `远端已经没有这条计划了 本地说了算 重建它`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = 7, syncState = PlanSyncState.SYNCED)),
            emptyList(),
        )

        val op = result.ops.single()
        assertTrue("远端删了，本地还在 → 重建", op is PlanOp.Create)
    }

    @Test
    fun `认领：远端已有内容一样的计划就补上远端 id 不再建一个`() {
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(localPlan(remoteId = null, syncState = PlanSyncState.PENDING_CREATE)),
            listOf(remotePlan(remoteId = 7)),
        )

        assertEquals(7, adopted.single().remoteId)
        assertEquals(PlanSyncState.SYNCED, adopted.single().syncState)
    }

    @Test
    fun `认领：内容不一样就不认领`() {
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(localPlan(remoteId = null, title = "本地写的")),
            listOf(remotePlan(remoteId = 7, title = "远端写的")),
        )

        assertNull(adopted.single().remoteId)
    }

    @Test
    fun `认领：药物不一样也不认领`() {
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(localPlan(remoteId = null, medicines = listOf(medicine))),
            listOf(remotePlan(remoteId = 7, medicines = listOf(LocalMedicineEntity("别的药", 1, null)))),
        )

        assertNull(adopted.single().remoteId)
    }

    @Test
    fun `认领之后对账不再产生创建操作`() {
        val result = Reconciler.reconcile(
            listOf(localPlan(remoteId = null, syncState = PlanSyncState.PENDING_CREATE)),
            listOf(remotePlan(remoteId = 7)),
        )

        assertTrue(
            "认领了就说明远端已经有了，不该再 POST 一次",
            result.ops.none { it is PlanOp.Create },
        )
    }

    @Test
    fun `时间没补零也认得出来是同一个时刻`() {
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(localPlan(remoteId = null, time = "08:00")),
            listOf(remotePlan(remoteId = 7, time = "8:00")),
        )

        assertEquals(7, adopted.single().remoteId)
    }

    @Test
    fun `远端也带外观描述且与本地相同 就当成一样`() {
        // 少了这一条：远端快照漏了 appearance → 每一轮都判成"远端漂移"
        // → 转 PENDING_UPDATE → 每 60 秒推一次 PUT，永远推不完。
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, "白色圆形片")),
        )
        val remote = remotePlan(
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, "白色圆形片")),
        )

        assertTrue(Reconciler.sameContent(local, remote))

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue("内容一样就不该再推一次", result.ops.isEmpty())
    }

    @Test
    fun `远端缺少外观描述而本地有值 判成内容不同`() {
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, "白色圆形片")),
        )
        val remote = remotePlan(
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, null)),
        )

        assertFalse(Reconciler.sameContent(local, remote))

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue(result.ops.single() is PlanOp.Update)
    }

    @Test
    fun `外观描述不一样时 不认领远端计划`() {
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(
                localPlan(
                    remoteId = null,
                    medicines = listOf(
                        LocalMedicineEntity("阿司匹林", 1, null, "白色圆形片"),
                    ),
                )
            ),
            listOf(
                remotePlan(
                    remoteId = 7,
                    medicines = listOf(
                        LocalMedicineEntity("阿司匹林", 1, null, "黄色片"),
                    ),
                )
            ),
        )

        assertNull(adopted.single().remoteId)
    }

    @Test
    fun `本地有参考照片而远端没有 判成内容相同 不产生更新`() {
        // 参考照片**只在本机**，后端不知道它 → 远端恒为 null。
        // 少了这一条：本地有 photoPath、远端没有 → 每轮都判成「远端漂移」
        // → 转 PENDING_UPDATE → 每 60 秒推一次 PUT，永远推不完，
        // 「待同步」计数也永远挂着。
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            medicines = listOf(
                LocalMedicineEntity("阿司匹林", 1, null, null, "medicine_photos/a.jpg"),
            ),
        )
        val remote = remotePlan(
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, null, null)),
        )

        assertTrue(Reconciler.sameContent(local, remote))

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue("内容一样就不该再推一次", result.ops.isEmpty())
    }

    @Test
    fun `本地有参考照片时也能认领远端计划`() {
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(
                localPlan(
                    remoteId = null,
                    syncState = PlanSyncState.PENDING_CREATE,
                    medicines = listOf(
                        LocalMedicineEntity("阿司匹林", 1, null, null, "medicine_photos/a.jpg"),
                    ),
                )
            ),
            listOf(
                remotePlan(
                    remoteId = 7,
                    medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, null, null)),
                )
            ),
        )

        assertEquals(7, adopted.single().remoteId)
        assertEquals(
            "认领不能把本地的参考照片弄丢",
            "medicine_photos/a.jpg",
            adopted.single().medicines.single().photoPath,
        )
    }

    @Test
    fun `远端赢的时候本地的参考照片不能丢`() {
        // 远端不知道参考照片，直接覆盖 = 参考照片消失 = 这味药再也核不了。
        val result = Reconciler.reconcile(
            listOf(
                localPlan(
                    remoteId = 7,
                    syncState = PlanSyncState.SYNCED,
                    title = "本地写的",
                    medicines = listOf(
                        LocalMedicineEntity("阿司匹林", 1, null, null, "medicine_photos/a.jpg"),
                    ),
                )
            ),
            listOf(
                remotePlan(
                    title = "远端写的",
                    medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, null, null)),
                )
            ),
            policy = ConflictPolicy.REMOTE_WINS,
        )

        assertEquals("远端写的", result.plans.single().title)
        assertEquals(
            "参考照片丢了，这味药就再也核不了",
            "medicine_photos/a.jpg",
            result.plans.single().medicines.single().photoPath,
        )
    }

    // ---------- 记录 ----------

    @Test
    fun `记录要等计划有远端 id 才能推`() {
        val ops = Reconciler.recordOps(
            records = listOf(record(syncState = RecordSyncState.PENDING_UPLOAD)),
            plans = listOf(localPlan(remoteId = null)),
        )

        assertTrue("计划还没推上去，记录必须等着", ops.isEmpty())
    }

    @Test
    fun `计划有远端 id 时记录可以推`() {
        val ops = Reconciler.recordOps(
            records = listOf(record(syncState = RecordSyncState.PENDING_UPLOAD)),
            plans = listOf(localPlan(remoteId = 7)),
        )

        val op = ops.single()
        assertEquals(7, op.remotePlanId)
        assertTrue(op.confirm)
    }

    @Test
    fun `已经同步过的记录不重复推`() {
        val ops = Reconciler.recordOps(
            records = listOf(record(syncState = RecordSyncState.SYNCED)),
            plans = listOf(localPlan(remoteId = 7)),
        )

        assertTrue(ops.isEmpty())
    }

    @Test
    fun `远端记录按名称快照反查本地计划`() {
        // /records 不带 plan_id：挂不上本地计划的话，
        // 别的设备已经吃过的药，本机仍会算进"下一顿"——老人会再吃一次。
        val merge = Reconciler.mergeRecords(
            local = emptyList(),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-14",
                    records = listOf(
                        DoseRecord(time = "08:00", title = "早间服药", status = DoseStatus.COMPLETED),
                    ),
                )
            ),
            plans = listOf(localPlan(localId = 3L, title = "早间服药")),
            nextLocalId = 1L,
        )

        assertEquals(3L, merge.records.single().planLocalId)
    }

    @Test
    fun `远端记录的时间没补零也能跟本地对上`() {
        // 后端不校验 time：远端可能是 "9:00"，本地是规范过的 "09:00"。
        val merge = Reconciler.mergeRecords(
            local = listOf(
                record(
                    syncState = RecordSyncState.PENDING_UPLOAD,
                    date = "2026-11-14",
                    time = "09:00",
                    title = "早间服药",
                )
            ),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-14",
                    records = listOf(
                        DoseRecord(time = "9:00", title = "早间服药", status = DoseStatus.COMPLETED),
                    ),
                )
            ),
        )

        assertEquals("同一条记录不该被导入两遍", 1, merge.records.size)
        assertEquals(
            "其实早就上传成功了",
            RecordSyncState.SYNCED,
            merge.records.single().syncState,
        )
    }

    @Test
    fun `远端记录导入成本地记录`() {
        val merge = Reconciler.mergeRecords(
            local = emptyList(),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-14",
                    records = listOf(
                        DoseRecord(time = "08:00", title = "早间服药", status = DoseStatus.COMPLETED),
                    ),
                )
            ),
            nextLocalId = 1L,
        )

        val record = merge.records.single()
        assertEquals("2026-11-14", record.date)
        assertEquals(DoseStatus.COMPLETED, record.status)
        assertEquals(RecordSyncState.SYNCED, record.syncState)
    }

    @Test
    fun `本地待上传的记录在远端找到了 同键的 就地标记成已同步`() {
        val merge = Reconciler.mergeRecords(
            local = listOf(
                record(
                    syncState = RecordSyncState.PENDING_UPLOAD,
                    date = "2026-11-14",
                    time = "08:00",
                    title = "早间服药",
                )
            ),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-14",
                    records = listOf(
                        DoseRecord(time = "08:00", title = "早间服药", status = DoseStatus.COMPLETED),
                    ),
                )
            ),
        )

        assertEquals(1, merge.records.size)
        assertEquals(
            "其实早就上传成功了，别再推一遍",
            RecordSyncState.SYNCED,
            merge.records.single().syncState,
        )
    }

    private fun record(
        syncState: RecordSyncState = RecordSyncState.PENDING_UPLOAD,
        date: String = "2026-11-15",
        time: String = "08:00",
        title: String? = "早间服药",
    ) = LocalRecordEntity(
        localId = 10L,
        planLocalId = 1L,
        titleSnapshot = title,
        date = date,
        time = time,
        status = DoseStatus.COMPLETED,
        syncState = syncState,
    )
}
