package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalDbOps
import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.data.repo.syncComparable
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID

/**
 * 冲突策略。
 *
 * 默认 [LOCAL_WINS]：本地是事实来源，后端是镜像。
 * 代价是**多端同时改同一个计划时，后同步的设备赢**。
 * 换策略是一行的事——参数留着就是为了以后想换时不用重写。
 */
enum class ConflictPolicy {
    LOCAL_WINS,
    REMOTE_WINS,
}

/** 远端计划的快照（`GET /plans` + `GET /plans/{id}` 的合并结果）。 */
data class RemotePlanSnapshot(
    val remoteId: Int,
    val title: String,
    /** `HH:mm`（远端可能没补零，比对时要规范化）。 */
    val time: String,
    val medicines: List<LocalMedicineEntity>,
    /**
     * 远端的重复规则。
     *
     * **null = 后端没有这个字段（老后端）= 未知**，不是「每天」。
     * 未知的时候**不比**——把 null 当成「每天」去比会恒判漂移，
     * 每 60 秒推一次 PUT，「待同步」计数永远不降。
     */
    val repeat: RepeatRule? = null,
)

/** 要推给后端的计划操作。 */
sealed interface PlanOp {
    val localId: Long

    data class Create(
        override val localId: Long,
        val title: String,
        val time: String,
        val medicines: List<LocalMedicineEntity>,
        /** 重复规则（跟着计划一起推）。 */
        val repeat: RepeatRule = RepeatRule(),
    ) : PlanOp

    data class Update(
        override val localId: Long,
        val remoteId: Int,
        val title: String,
        val time: String,
        val medicines: List<LocalMedicineEntity>,
        /** 重复规则（跟着计划一起推）。 */
        val repeat: RepeatRule = RepeatRule(),
    ) : PlanOp

    data class Delete(
        override val localId: Long,
        val remoteId: Int,
    ) : PlanOp
}

/** 要推给后端的记录操作。 */
data class RecordUploadOp(
    val localId: Long,
    val planLocalId: Long,
    /** 后端 plan_id。**计划还没同步时这个操作根本不会生成。 */
    val remotePlanId: Int,
    val date: String,
    val time: String,
    val titleSnapshot: String?,
    val confirm: Boolean,
    /** 本次服药是否经过拍照核对（跟着记录一起推给后端）。 */
    val verified: Boolean,
    val delayMinutes: Int?,
)

/** 对账的结果。 */
data class Reconciliation(
    /** 合并后的本地计划（导入的远端计划已经加进来了）。 */
    val plans: List<LocalPlanEntity>,
    /** 需要推给后端的计划操作。 */
    val ops: List<PlanOp>,
    /** 这一轮从远端导入的本地 id。 */
    val importedPlanIds: List<Long>,
    /** 下一个可分配的本地 id。 */
    val nextLocalId: Long,
)

/** 记录合并的结果。 */
data class RecordMerge(
    val records: List<LocalRecordEntity>,
    val nextLocalId: Long,
)

/**
 * 本地 ↔ 远端的对账。
 *
 * **全部是纯函数**（不碰网络、不碰文件、不碰时钟），所以规则表可以逐条单测。
 *
 * 规则（本地是权威，远端是镜像）：
 *
 * | 情况 | 动作 |
 * |---|---|
 * | 本地 `remoteId == null` | `Create` |
 * | 本地 `PENDING_UPDATE` | `Update` |
 * | 本地 `PENDING_DELETE` | `Delete` |
 * | 本地 `SYNCED` 但远端内容不同 | 本地赢 → 转 `PENDING_UPDATE`；远端赢 → 用远端覆盖本地 |
 * | 本地 `SYNCED` 但远端已经没有这条 | `Create`（重建，本地说了算） |
 * | 远端有、本地没有 | 导入（别的设备加的） |
 */
object Reconciler {

    /**
     * 远端有、本地没有的计划 → **导入**。
     *
     * 导入的计划直接是 `SYNCED`（它本来就跟后端一致），并分一个新的本地 id。
     */
    fun reconcile(
        local: List<LocalPlanEntity>,
        remote: List<RemotePlanSnapshot>,
        policy: ConflictPolicy = ConflictPolicy.LOCAL_WINS,
        nextLocalId: Long = local.maxOfOrNull { it.localId + 1 } ?: 1L,
    ): Reconciliation {
        // 先认领：本地标着 PENDING_CREATE，但远端已经有内容完全一样的计划了
        // ——说明上次的 POST 其实落地了，只是 remoteId 没写回。
        // 认领它，别再建一个一模一样的。
        val adopted = adoptMatchingRemote(local, remote)

        val remoteById = remote.associateBy { it.remoteId }
        val matchedRemoteIds = mutableSetOf<Int>()
        val ops = mutableListOf<PlanOp>()
        val merged = mutableListOf<LocalPlanEntity>()

        var nextId = nextLocalId

        for (plan in adopted) {
            val remotePlan = plan.remoteId?.let { remoteById[it] }

            when (plan.syncState) {
                PlanSyncState.PENDING_DELETE -> {
                    // 墓碑：后端见过它，要删掉。
                    if (plan.remoteId != null) {
                        ops += PlanOp.Delete(plan.localId, plan.remoteId)
                    }
                    merged += plan
                }

                PlanSyncState.PENDING_CREATE -> {
                    ops += PlanOp.Create(
                        localId = plan.localId,
                        title = plan.title,
                        time = plan.time,
                        medicines = plan.medicines,
                        repeat = plan.repeat,
                    )
                    merged += plan
                }

                PlanSyncState.PENDING_UPDATE -> {
                    if (plan.remoteId != null) {
                        ops += PlanOp.Update(
                            localId = plan.localId,
                            remoteId = plan.remoteId,
                            title = plan.title,
                            time = plan.time,
                            medicines = plan.medicines,
                            repeat = plan.repeat,
                        )
                    }
                    merged += plan
                }

                PlanSyncState.SYNCED -> {
                    if (remotePlan == null) {
                        // 远端已经没有了（别处删了）：本地说了算 → 重建。
                        // **远端 id 要作废**：留着它，下一轮对账还会判成"远端没有"，
                        // 而 `PUT /plans/{旧id}` 会一直失败。改成"待创建"，
                        // 让 pushPlans 重新建一条。
                        ops += PlanOp.Create(
                            localId = plan.localId,
                            title = plan.title,
                            time = plan.time,
                            medicines = plan.medicines,
                            repeat = plan.repeat,
                        )
                        merged += plan.copy(
                            remoteId = null,
                            syncState = PlanSyncState.PENDING_CREATE,
                        )
                    } else {
                        matchedRemoteIds += remotePlan.remoteId
                        if (sameContent(plan, remotePlan)) {
                            merged += plan
                        } else {
                            merged += when (policy) {
                                ConflictPolicy.LOCAL_WINS ->
                                    plan.copy(syncState = PlanSyncState.PENDING_UPDATE).also {
                                        ops += PlanOp.Update(
                                            localId = plan.localId,
                                            remoteId = remotePlan.remoteId,
                                            title = plan.title,
                                            time = plan.time,
                                            medicines = plan.medicines,
                                            repeat = plan.repeat,
                                        )
                                    }

                                ConflictPolicy.REMOTE_WINS -> plan.copy(
                                    title = remotePlan.title,
                                    time = LocalDbOps.normalizeTime(remotePlan.time),
                                    // 重复规则也要跟着换：`copy` 不写这个字段
                                    // 就等于把它抹回默认值「每天」。
                                    // 远端没这个字段（老后端）时保留本地那份。
                                    repeat = remotePlan.repeat ?: plan.repeat,
                                    // 参考照片只在本机，远端不知道它：直接覆盖等于
                                    // **把参考照片弄丢**——这味药就再也核不了了。
                                    // 按**药名**把本地的 photoPath 找回来。
                                    medicines = remotePlan.medicines.map { remote ->
                                        val photo = plan.medicines
                                            .firstOrNull { it.name == remote.name }
                                            ?.photoPath
                                        if (photo != null) {
                                            remote.copy(photoPath = photo)
                                        } else {
                                            remote
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 远端有、本地没有 → 导入。
        val importedPlanIds = mutableListOf<Long>()
        for (remotePlan in remote) {
            if (remotePlan.remoteId in matchedRemoteIds) continue
            // 本地已经有同一 remoteId 的行（上面循环里没匹配上说明它不是 SYNCED 状态，
            // 比如 PENDING_DELETE），那就不重复导入。
            if (adopted.any { it.remoteId == remotePlan.remoteId }) continue

            val imported = LocalPlanEntity(
                localId = nextId++,
                remoteId = remotePlan.remoteId,
                title = remotePlan.title,
                time = LocalDbOps.normalizeTime(remotePlan.time),
                medicines = remotePlan.medicines,
                syncState = PlanSyncState.SYNCED,
                updatedAt = 0L,
                // 导入的计划也要带上重复规则：漏了的话它会被当成「每天都吃」。
                // 远端没这个字段（老后端）时就是「每天」。
                repeat = remotePlan.repeat ?: RepeatRule(),
            )
            merged += imported
            importedPlanIds += imported.localId
        }

        return Reconciliation(
            plans = merged,
            ops = ops,
            importedPlanIds = importedPlanIds,
            nextLocalId = nextId,
        )
    }

    /**
     * 内容是否相同（标题 + 时间 + 药物清单 + 重复规则）。
     *
     * 时间两边都规范化再比——后端不校验 `time`，远端可能是 `"9:00"`，
     * 本地是 `"09:00"`，它们指的是同一个时刻。
     *
     * 重复规则**归一化后**再比：「周一三五」和「三五周一」是同一条规则，
     * 后端也是去重升序返回的——按原样比会判成漂移。
     *
     * ⚠️ **远端没有 repeat 字段（老后端）时不比**：那是「未知」不是「每天」。
     * 把未知当成「每天」去比 → 恒判漂移 → 每 60 秒推一次 PUT，
     * 「待同步」计数永远不降（`appearance` 那个坑的同款）。
     */
    fun sameContent(local: LocalPlanEntity, remote: RemotePlanSnapshot): Boolean =
        local.title == remote.title &&
            LocalDbOps.normalizeTime(local.time) ==
            LocalDbOps.normalizeTime(remote.time) &&
            // 参考照片只在本机，远端恒为 null：比对时必须忽略它，
            // 否则每一轮都判成「远端漂移」→ 每 60 秒推一次 PUT，永远推不完。
            // **两边都过投影**（对称），只过一边照样不相等。
            local.medicines.map { it.syncComparable() } ==
            remote.medicines.map { it.syncComparable() } &&
            // 远端没这个字段 → 不知道，不判漂移。
            (remote.repeat == null ||
                local.repeat.normalized() == remote.repeat.normalized())

    /**
     * 认领：本地标着 `PENDING_CREATE`（remoteId 为 null），但远端已经有
     * **内容完全一样**的计划了 → 说明上次的 `POST /plans` 其实落地了，
     * 只是 remoteId 没来得及写回（崩溃窗口）。
     *
     * 认领它（把 remoteId 补上、状态转 SYNCED），**不要再建一个一模一样的**。
     *
     * ⚠️ **认领不比 repeat**：认领的语义是「找回**同一条**」，判据是**身份**
     * （标题 + 时间 + 药物）。repeat 是**内容**——内容不同 ≠ 不是同一条。
     * 比了会出事：本地 PENDING_CREATE 的是「每周一三五」，远端有一条
     * 标题/时间/药物完全相同但 repeat 是「每天」的 → 不认领 → 走 POST
     * → **建出第二条同名计划 → 两条都排闹钟 → 一天响两次**。
     *
     * **认领不比 repeat，对账要比 repeat**——这两件事语义不同，别混。
     */
    fun adoptMatchingRemote(
        local: List<LocalPlanEntity>,
        remote: List<RemotePlanSnapshot>,
    ): List<LocalPlanEntity> {
        // 已经被别的本地行占用的远端 id：不能抢。
        // 抢了会出现两条本地计划共用一个 remoteId——改一条会改到另一条，
        // 删一条会把另一条的远端也删掉。
        val takenRemoteIds = local.mapNotNull { it.remoteId }.toSet()

        return local.map { plan ->
        if (plan.remoteId != null || plan.syncState != PlanSyncState.PENDING_CREATE) {
            plan
        } else {
            val match = remote.firstOrNull { candidate ->
                candidate.remoteId !in takenRemoteIds &&
                    candidate.title == plan.title &&
                    LocalDbOps.normalizeTime(candidate.time) ==
                    LocalDbOps.normalizeTime(plan.time) &&
                    // 参考照片只在本机，比对时忽略（两边都过投影）。
                    candidate.medicines.map { it.syncComparable() } ==
                    plan.medicines.map { it.syncComparable() }
            }
            if (match == null) {
                plan
            } else {
                plan.copy(remoteId = match.remoteId, syncState = PlanSyncState.SYNCED)
            }
        }
        }
    }

    /**
     * 要推给后端的记录操作。
     *
     * **计划还没有 remoteId 的记录不生成操作**——后端按 `plan_id` 认计划，
     * 发了只会得到「服药计划不存在」。这类记录保持 `PENDING_UPLOAD`，
     * 等计划同步成功了下一轮再推。
     */
    fun recordOps(
        records: List<LocalRecordEntity>,
        plans: List<LocalPlanEntity>,
    ): List<RecordUploadOp> {
        val remoteIdByLocalId = plans.mapNotNull { plan ->
            plan.remoteId?.let { plan.localId to it }
        }.toMap()

        return records.mapNotNull { record ->
            if (record.syncState != RecordSyncState.PENDING_UPLOAD) return@mapNotNull null
            val remotePlanId = remoteIdByLocalId[record.planLocalId] ?: return@mapNotNull null
            RecordUploadOp(
                localId = record.localId,
                planLocalId = record.planLocalId,
                remotePlanId = remotePlanId,
                date = record.date,
                time = record.time,
                titleSnapshot = record.titleSnapshot,
                confirm = record.op == RecordOp.CONFIRM,
                verified = record.verified,
                delayMinutes = record.delayMinutes,
            )
        }
    }

    /**
     * 合并远端记录。
     *
     * - 远端有、本地没有 → 导入（别的设备确认的）。
     * - 本地有**待上传**的、而且 `(日期, 时刻, 计划名)` 对得上 → 判定「其实已经上传了」，
     *   就地标记成 `SYNCED`。这条修的是崩溃窗口：后端写成功了、本地没来得及改状态。
     * - 本地有**已同步**的 → 原样保留（本地状态可能更新，比如"延迟完成"）。
     *
     * 匹配键里的时间**两边都规范化**：后端不校验 `time`，远端可能是 `"9:00"`，
     * 本地是 `"09:00"`，不规范化就会把同一件事当成两条。
     */
    fun mergeRecords(
        local: List<LocalRecordEntity>,
        remote: List<RecordsGroup>,
        plans: List<LocalPlanEntity> = emptyList(),
        nextLocalId: Long = local.maxOfOrNull { it.localId + 1 } ?: 1L,
    ): RecordMerge {
        var merged = local
        var nextId = nextLocalId

        // `/records` 不带 plan_id：按**名称快照**反查本地计划。
        // 反查不到就挂到"未知计划"上——但那意味着本机算不出"这一顿吃没吃"，
        // 所以宁可按标题再兜一层（见 TodayPlanner.statusOf）。
        val localIdByTitle = plans.mapNotNull { plan ->
            plan.title.takeIf { it.isNotBlank() }?.let { it to plan.localId }
        }.toMap()

        for (group in remote) {
            for (remoteRecord in group.records) {
                val remoteTime = LocalDbOps.normalizeTime(remoteRecord.time)
                val key = Triple(group.date, remoteTime, remoteRecord.title)
                val existing = merged.firstOrNull {
                    Triple(it.date, LocalDbOps.normalizeTime(it.time), it.titleSnapshot) == key
                }
                merged = when {
                    existing == null -> merged + LocalRecordEntity(
                        localId = nextId++,
                        planLocalId = remoteRecord.title?.let { localIdByTitle[it] }
                            ?: UNKNOWN_PLAN_ID,
                        remotePlanId = null,
                        titleSnapshot = remoteRecord.title,
                        date = group.date,
                        time = remoteTime,
                        status = remoteRecord.status,
                        verified = remoteRecord.verified,
                        syncState = RecordSyncState.SYNCED,
                        op = RecordOp.CONFIRM,
                    )

                    existing.syncState == RecordSyncState.PENDING_UPLOAD ->
                        // 其实已经上传过了：就地标记成已同步，别再推一遍。
                        merged.map {
                            if (it.localId == existing.localId) {
                                it.copy(syncState = RecordSyncState.SYNCED)
                            } else {
                                it
                            }
                        }

                    else -> merged
                }
            }
        }
        return RecordMerge(records = merged, nextLocalId = nextId)
    }

    /** 导入的远端记录不知道属于哪个本地计划（`/records` 不带 plan_id）。 */
    const val UNKNOWN_PLAN_ID = UNKNOWN_PLAN_LOCAL_ID
}
