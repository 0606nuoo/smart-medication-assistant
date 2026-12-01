package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureTimeMillis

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
        repeat: RepeatRule = RepeatRule(),
        remoteVersion: Int = 0,
    ) = LocalPlanEntity(
        localId = localId,
        remoteId = remoteId,
        title = title,
        time = time,
        medicines = medicines,
        syncState = syncState,
        repeat = repeat,
        remoteVersion = remoteVersion,
    )

    private fun remotePlan(
        remoteId: Int = 7,
        title: String = "早间服药",
        time: String = "08:00",
        medicines: List<LocalMedicineEntity> = listOf(medicine),
        repeat: RepeatRule? = null,
        version: Int? = null,
    ) = RemotePlanSnapshot(remoteId, title, time, medicines, repeat, version)

    /** 每周指定的星期（ISO 编号：1 = 周一 … 7 = 周日）。 */
    private fun weekly(vararg days: Int) = RepeatRule(
        type = RepeatType.WEEKLY,
        daysOfWeek = days.toSet(),
    )

    // ---------- 多设备：远端更新而本机没改过 ----------

    /**
     * 远端更新、而本机**没有待推编辑** → **导入远端镜像，不推 PUT**。
     *
     * ⚠️ 这是多设备「乒乓」的根源：旧逻辑一律 LOCAL_WINS →
     * 设备 B 拿它**落后的**副本覆盖设备 A 的新内容 → A 再推回去 →
     * 每轮两次 PUT，永远推不完。
     *
     * 新的判据：「远端比我上次看到的更新」+「本机没改过」= 本机只是**落后**。
     */
    @Test
    fun `远端更新而本机没改过时导入远端 不推 PUT`() {
        val local = listOf(
            localPlan(
                remoteId = 5,
                title = "旧标题",
                syncState = PlanSyncState.SYNCED,
                remoteVersion = 1,
            ),
        )
        val remote = listOf(remotePlan(remoteId = 5, title = "新标题", version = 2))

        val result = Reconciler.reconcile(local, remote)

        assertTrue(
            "本机只是落后，不该拿落后的副本去覆盖远端",
            result.ops.isEmpty(),
        )
        assertEquals("新标题", result.plans.single().title)
        assertEquals(
            "要记住我看到的远端版本",
            2,
            result.plans.single().remoteVersion,
        )
    }

    /**
     * 本机**有待推编辑** → 保留本机的编辑（本地是权威），照旧推 PUT。
     */
    @Test
    fun `本机有待推编辑时保留本机的编辑`() {
        val local = listOf(
            localPlan(
                remoteId = 5,
                title = "本机改的",
                syncState = PlanSyncState.PENDING_UPDATE,
                remoteVersion = 1,
            ),
        )
        val remote = listOf(remotePlan(remoteId = 5, title = "远端改的", version = 2))

        val result = Reconciler.reconcile(local, remote)

        assertEquals("本机的编辑要保留", "本机改的", result.plans.single().title)
        assertEquals(1, result.ops.size)
    }

    /**
     * **不知道远端版本**（老后端 / 老库）→ 保持原行为（推 PUT）。
     *
     * ⚠️ 把「不知道」当成「远端更新」会让老库第一次同步就丢掉本机内容——
     * 那不是修复，是新 bug。
     */
    @Test
    fun `不知道远端版本时保持原行为`() {
        val local = listOf(
            localPlan(
                remoteId = 5,
                title = "旧标题",
                syncState = PlanSyncState.SYNCED,
                remoteVersion = 0,
            ),
        )
        val remote = listOf(remotePlan(remoteId = 5, title = "新标题", version = null))

        val result = Reconciler.reconcile(local, remote)

        assertEquals("不知道的时候照旧推 PUT", 1, result.ops.size)
        assertEquals(PlanSyncState.PENDING_UPDATE, result.plans.single().syncState)
    }

    /** 内容一样时也要把版本记成最新的（否则下一轮又判成漂移）。 */
    @Test
    fun `内容一样时把远端版本记成最新的`() {
        val local = listOf(
            localPlan(remoteId = 5, syncState = PlanSyncState.SYNCED, remoteVersion = 1),
        )
        val remote = listOf(remotePlan(remoteId = 5, version = 3))

        val result = Reconciler.reconcile(local, remote)

        assertEquals(3, result.plans.single().remoteVersion)
        assertTrue(result.ops.isEmpty())
    }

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
    fun `本地没有外观描述而远端是空串 算一样`() {
        // 远端镜像里「没填」就是空串（后端没有 null），本地表单产出的是 null
        // （`appearance.trim().ifBlank { null }`）。
        // 不把两者统一的话：**每一条没写外观描述的计划**都判成「远端漂移」
        // → 每 60 秒推一次 PUT，永远推不完，「待同步」计数也永远挂着。
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, null)),
        )
        val remote = remotePlan(
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, "", "")),
        )

        assertTrue(
            "null 与空串在远端镜像是同一件事，不该判成漂移",
            Reconciler.sameContent(local, remote),
        )

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue("内容一样就不该再推一次", result.ops.isEmpty())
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

    // ---------- 重复规则 ----------

    @Test
    fun `重复规则不一样 判成内容不同`() {
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            repeat = weekly(1, 3, 5),
        )
        val remote = remotePlan(repeat = RepeatRule())

        assertFalse(Reconciler.sameContent(local, remote))

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue("规则变了就该推一次", result.ops.single() is PlanOp.Update)
    }

    @Test
    fun `重复规则一样 判成内容相同`() {
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            repeat = weekly(1, 3, 5),
        )
        val remote = remotePlan(repeat = weekly(1, 3, 5))

        assertTrue(Reconciler.sameContent(local, remote))

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue("内容一样就不该再推一次", result.ops.isEmpty())
    }

    @Test
    fun `星期顺序不同也算同一条规则`() {
        // 后端把星期去重并按升序返回：「三五周一」与「周一三五」是同一条规则。
        // 按顺序比 → 判成漂移 → 每 60 秒推一次 PUT，永远推不完。
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            repeat = weekly(1, 3, 5),
        )
        val remote = remotePlan(repeat = weekly(5, 3, 1))

        assertTrue(Reconciler.sameContent(local, remote))
    }

    @Test
    fun `远端没有重复规则时不知道 不判漂移`() {
        // 老后端压根没有 repeat 字段 → 那是「未知」，不是「每天」。
        // 把未知当成「每天」→ 恒判漂移 → 每 60 秒推一次 PUT，待同步计数永远不降。
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            repeat = weekly(1, 3, 5),
        )
        val remote = remotePlan(repeat = null)

        assertTrue(Reconciler.sameContent(local, remote))

        val result = Reconciler.reconcile(listOf(local), listOf(remote))

        assertTrue("远端不知道规则，就不该推", result.ops.isEmpty())
    }

    @Test
    fun `参考照片照样被忽略 重复规则照样要比`() {
        // 参考照片只在本机（`syncComparable` 投影忽略它），
        // 重复规则是远端也有的字段（**不进**那个投影）→ 规则变了照样判漂移。
        val local = localPlan(
            remoteId = 7,
            syncState = PlanSyncState.SYNCED,
            medicines = listOf(
                LocalMedicineEntity("阿司匹林", 1, null, null, "medicine_photos/a.jpg"),
            ),
            repeat = weekly(1, 3, 5),
        )
        val remote = remotePlan(
            medicines = listOf(LocalMedicineEntity("阿司匹林", 1, null, null, null)),
            repeat = RepeatRule(),
        )

        assertFalse(Reconciler.sameContent(local, remote))
    }

    @Test
    fun `认领不比重复规则 只差规则也要认领`() {
        // 认领的语义是「找回**同一条**」，判据是身份（标题 + 时间 + 药物）；
        // repeat 是**内容**——内容不同 ≠ 不是同一条。
        // 比了就会走 POST → **建出第二条同名计划 → 两条都排闹钟 → 一天响两次**。
        val adopted = Reconciler.adoptMatchingRemote(
            listOf(
                localPlan(
                    remoteId = null,
                    syncState = PlanSyncState.PENDING_CREATE,
                    repeat = weekly(1, 3, 5),
                )
            ),
            listOf(remotePlan(remoteId = 7, repeat = RepeatRule())),
        )

        assertEquals(7, adopted.single().remoteId)
        assertEquals(PlanSyncState.SYNCED, adopted.single().syncState)
    }

    @Test
    fun `认领时不比较重复规则`() {
        val result = Reconciler.reconcile(
            listOf(
                localPlan(
                    remoteId = null,
                    syncState = PlanSyncState.PENDING_CREATE,
                    repeat = weekly(1, 3, 5),
                )
            ),
            listOf(remotePlan(remoteId = 7, repeat = RepeatRule())),
        )

        assertTrue(
            "认领了就说明远端已经有了，不该再 POST 一次",
            result.ops.none { it is PlanOp.Create },
        )
    }

    @Test
    fun `远端赢的时候重复规则也换成远端的`() {
        val result = Reconciler.reconcile(
            listOf(
                localPlan(
                    remoteId = 7,
                    syncState = PlanSyncState.SYNCED,
                    repeat = weekly(1, 3, 5),
                )
            ),
            listOf(remotePlan(repeat = RepeatRule())),
            policy = ConflictPolicy.REMOTE_WINS,
        )

        assertEquals(RepeatRule(), result.plans.single().repeat)
    }

    @Test
    fun `导入远端计划时重复规则一起带过来`() {
        val result = Reconciler.reconcile(
            emptyList(),
            listOf(remotePlan(remoteId = 7, repeat = weekly(1, 3, 5))),
            nextLocalId = 5L,
        )

        assertEquals(weekly(1, 3, 5), result.plans.single().repeat)
    }

    @Test
    fun `远端没有重复规则时导入的计划就是每天`() {
        val result = Reconciler.reconcile(
            emptyList(),
            listOf(remotePlan(remoteId = 7, repeat = null)),
            nextLocalId = 5L,
        )

        assertEquals(RepeatRule(), result.plans.single().repeat)
    }

    @Test
    fun `新建与修改计划时重复规则跟着一起推`() {
        val created = Reconciler.reconcile(
            listOf(localPlan(repeat = weekly(1, 3, 5))),
            emptyList(),
        ).ops.single()

        assertEquals(weekly(1, 3, 5), (created as PlanOp.Create).repeat)

        val updated = Reconciler.reconcile(
            listOf(
                localPlan(
                    remoteId = 7,
                    syncState = PlanSyncState.PENDING_UPDATE,
                    repeat = weekly(1, 3, 5),
                )
            ),
            listOf(remotePlan(repeat = weekly(1, 3, 5))),
        ).ops.single()

        assertEquals(weekly(1, 3, 5), (updated as PlanOp.Update).repeat)
    }

    // ---------- 记录 ----------

    /**
     * 远端说这条**已完成**，本地还停在「待完成」→ **采纳远端的状态**。
     *
     * ⚠️ 增量拉取让这个窗口更容易出现：远端确认过了，本机这条还是
     * pending → 界面显示「待完成」（老人会以为还没吃，可能再吃一次）。
     */
    @Test
    fun `远端已完成而本地还待完成时采纳远端状态`() {
        val merge = Reconciler.mergeRecords(
            local = listOf(
                record(
                    syncState = RecordSyncState.SYNCED,
                    status = DoseStatus.PENDING,
                ),
            ),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-15",
                    records = listOf(
                        DoseRecord(
                            time = "08:00",
                            title = "早间服药",
                            status = DoseStatus.COMPLETED,
                            verified = true,
                        ),
                    ),
                ),
            ),
        )

        val merged = merge.records.single()
        assertEquals(DoseStatus.COMPLETED, merged.status)
        assertTrue("核对过就是核对过", merged.verified)
    }

    /**
     * ⚠️ **待上传的记录不采纳远端状态**。
     *
     * 它还没推上去，远端那条是**另一条**记录（或者根本没有）——
     * 采纳了就等于把本机的待上传记录改成"已完成"，那这一顿就再也不会上传了。
     */
    @Test
    fun `待上传的记录不采纳远端状态`() {
        val merge = Reconciler.mergeRecords(
            local = listOf(
                record(
                    syncState = RecordSyncState.PENDING_UPLOAD,
                    status = DoseStatus.PENDING,
                ),
            ),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-15",
                    records = listOf(
                        DoseRecord(
                            time = "08:00",
                            title = "早间服药",
                            status = DoseStatus.COMPLETED,
                            verified = true,
                        ),
                    ),
                ),
            ),
        )

        val merged = merge.records.single()
        assertEquals(
            "待上传的记录不采纳远端的状态（它还没推上去）",
            DoseStatus.PENDING,
            merged.status,
        )
        assertEquals(
            // ⚠️ 但**同步状态**照旧标成「已同步」：远端有一条同键的记录，
            // 说明这次服用**其实早就上传过了**（崩在「写记录」与「标已处理」之间
            // 那个窗口）。照旧标成已同步 → 别再推一遍。
            RecordSyncState.SYNCED,
            merged.syncState,
        )
    }

    /** `verified` **只升不降**：远端没带核对信息时不能把本地的 true 抹成 false。 */
    @Test
    fun `核对标记只升不降`() {
        val merge = Reconciler.mergeRecords(
            local = listOf(
                record(
                    syncState = RecordSyncState.SYNCED,
                    status = DoseStatus.COMPLETED,
                    verified = true,
                ),
            ),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-15",
                    records = listOf(
                        DoseRecord(
                            time = "08:00",
                            title = "早间服药",
                            status = DoseStatus.COMPLETED,
                            verified = false,
                        ),
                    ),
                ),
            ),
        )

        assertTrue("核对过就是核对过，不能被抹掉", merge.records.single().verified)
    }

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
    fun `远端记录不会清掉本机的推延时刻`() {
        // 推延时刻**只在本机**（后端镜像里没有这个字段）。
        // 远端把这条记录拉回来时，本机的「推到 08:10」必须原样保住——
        // 弄丢了，首页就又显示成原定的 08:00，跟闹钟对着干。
        val merge = Reconciler.mergeRecords(
            local = listOf(
                record(
                    syncState = RecordSyncState.PENDING_UPLOAD,
                    date = "2026-11-15",
                    time = "08:00",
                    snoozeUntil = 1_763_000_000_000L,
                )
            ),
            remote = listOf(
                RecordsGroup(
                    date = "2026-11-15",
                    records = listOf(
                        DoseRecord(time = "08:00", title = "早间服药", status = DoseStatus.PENDING),
                    ),
                )
            ),
            plans = listOf(localPlan(remoteId = 7)),
            nextLocalId = 20L,
        )

        assertEquals(1_763_000_000_000L, merge.records.single().snoozeUntil)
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

    // ---------- 规模护栏：不能是 O(n²) ----------

    /**
     * 一个会**数遍历次数**的列表。
     *
     * ⚠️ **为什么数次数而不是数时间**：墙钟时间受机器与 JIT 影响，同一份代码
     * 在 CI 与本机可能差好几倍；「扫了多少个元素」是确定的。
     *
     * O(n²) 的实现扫的元素数是 n²/2 量级，n=1000 时是 50 万；
     * 索引实现只扫 n 个。断言的是**量级**，不是精确值。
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

    @Test
    fun `认领远端计划不是平方复杂度`() {
        // 1000 条本地待创建计划 + 1000 条远端计划。
        // 原来每一行都要线性扫一遍远端（1000 × 1000 = 100 万次遍历）。
        val local = (1..1000).map { i ->
            localPlan(localId = i.toLong(), title = "计划 $i", time = "08:00")
        }
        val remote = (1..1000).map { i ->
            remotePlan(remoteId = i, title = "计划 $i", time = "08:00")
        }
        val counting = CountingList(remote)

        Reconciler.adoptMatchingRemote(local, counting)

        assertTrue(
            "认领不该是平方复杂度：扫了 ${counting.scanned} 个元素，" +
                "1000 条时平方实现要扫约 100 万个",
            counting.scanned < 100_000,
        )
    }

    @Test
    fun `合并记录不是平方复杂度`() {
        // 1000 条本地记录 + 1000 条远端记录。
        // 原来每条远端记录都要线性扫一遍本地（1000 × 1000 = 100 万次遍历），
        // 而且追加用的是 `merged = merged + 新记录`——每次都拷贝整个列表。
        //
        // ⚠️ **只数入参的遍历是不够的**：`merged = merged + 新记录` 与
        // `merged.map { }` 每次都**重建**整个列表，那些拷贝不经过入参，
        // 数不到。所以这里用**墙钟**给一个宽松的护栏：
        // 平方实现在 1000 条时要拷贝约 50 万个元素，索引实现几乎不拷。
        //
        // 阈值给得很宽（2 秒）：机器慢一点也不会误报，
        // 而平方实现比线性实现慢两个数量级，噪声抓不住那种差距。
        val local = (1..1000).map { i ->
            LocalRecordEntity(
                localId = i.toLong(),
                planLocalId = 1L,
                titleSnapshot = "已有 $i",
                date = "2026-11-01",
                time = "08:00",
                status = DoseStatus.COMPLETED,
                syncState = RecordSyncState.SYNCED,
                op = RecordOp.CONFIRM,
            )
        }
        val remote = (1..1000).map { i ->
            RecordsGroup(
                date = "2026-11-01",
                records = listOf(
                    DoseRecord(
                        time = "08:00",
                        title = "远端 $i",
                        status = DoseStatus.COMPLETED,
                        verified = false,
                    )
                ),
            )
        }

        val elapsed = measureTimeMillis {
            Reconciler.mergeRecords(local, remote)
        }

        assertTrue(
            "合并记录不该是平方复杂度：1000 条花了 ${elapsed}ms",
            elapsed < 2_000,
        )
    }

    private fun record(
        syncState: RecordSyncState = RecordSyncState.PENDING_UPLOAD,
        date: String = "2026-11-15",
        time: String = "08:00",
        title: String? = "早间服药",
        snoozeUntil: Long? = null,
        status: DoseStatus = DoseStatus.COMPLETED,
        verified: Boolean = false,
    ) = LocalRecordEntity(
        localId = 10L,
        planLocalId = 1L,
        titleSnapshot = title,
        date = date,
        time = time,
        status = status,
        syncState = syncState,
        snoozeUntil = snoozeUntil,
        verified = verified,
    )
}
