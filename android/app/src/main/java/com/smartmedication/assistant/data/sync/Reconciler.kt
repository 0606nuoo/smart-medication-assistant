package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalDbOps
import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.data.repo.syncComparable
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID

/**
 * 记录的**匹配键**：日期 + 规范化时刻 + 名称快照。
 *
 * ⚠️ **时间两边都规范化**：后端不校验 `time`，远端可能是 `"9:00"`，
 * 本地是 `"09:00"`，不规范化就会把同一件事当成两条。
 */
private data class RecordKey(
    val date: String,
    val time: String,
    val title: String?,
)

/**
 * 计划的**身份键**。
 *
 * 用来判「这两条是不是同一条计划」——标题 + 规范化时刻 + 药物清单。
 *
 * ⚠️ **不含 repeat**：repeat 是**内容**不是身份。
 * 拿 repeat 判身份会出事：本地待创建的是「每周一三五」，远端有一条
 * 标题/时间/药物完全相同但 repeat 是「每天」的 → 不认领 → 走 POST
 * → **建出第二条同名计划 → 两条都排闹钟 → 一天响两次 → 老人吃两次药**。
 *
 * 「认领不比 repeat，对账要比 repeat」——这两件事语义不同，别混。
 */
private data class PlanIdentityKey(
    val title: String,
    val time: String,
    val medicines: List<LocalMedicineEntity>,
)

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
    /**
     * 远端的版本号（乐观并发护栏）。
     *
     * ⚠️ **null = 后端没有这个字段（老后端）= 不知道**：
     * 不知道的时候**不做版本判断**（不导入远端、也不带 base_version），
     * 行为与今天完全一样。
     */
    val version: Int? = null,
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
                            // 内容一样：只是把「我看到的远端版本」记成最新的。
                            merged += plan.copy(
                                remoteVersion = remotePlan.version ?: plan.remoteVersion,
                            )
                        } else if (remoteIsNewer(plan, remotePlan)) {
                            // ⚠️ **远端更新，而本机没有待推编辑**（这行是 SYNCED）：
                            // 本机只是**落后**，不是"本机改过"。
                            // → **导入远端镜像**，**不推 PUT**。
                            //
                            // 旧逻辑在这里一律 LOCAL_WINS → 推 PUT →
                            // 设备 B 用它落后的副本覆盖设备 A 的新内容 →
                            // A 再推回去 → **乒乓**（每轮两次 PUT，永远推不完）。
                            merged += adoptRemote(plan, remotePlan)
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

                                ConflictPolicy.REMOTE_WINS -> adoptRemote(plan, remotePlan)
                            }
                        }
                    }
                }
            }
        }

        // 远端有、本地没有 → 导入。
        val importedPlanIds = mutableListOf<Long>()
        // ⚠️ **用集合判定，不用线性扫**：
        // 原来每条远端计划都要 `adopted.any { ... }` 扫一遍本地——O(远端 × 本地)。
        val adoptedRemoteIds = adopted.mapNotNull { it.remoteId }.toSet()
        for (remotePlan in remote) {
            if (remotePlan.remoteId in matchedRemoteIds) continue
            // 本地已经有同一 remoteId 的行（上面循环里没匹配上说明它不是 SYNCED 状态，
            // 比如 PENDING_DELETE），那就不重复导入。
            if (remotePlan.remoteId in adoptedRemoteIds) continue

            val imported = LocalPlanEntity(
                localId = nextId++,
                remoteId = remotePlan.remoteId,
                title = remotePlan.title,
                time = LocalDbOps.normalizeTime(remotePlan.time),
                medicines = remotePlan.medicines,
                syncState = PlanSyncState.SYNCED,
                updatedAt = 0L,
                // 记住「我看到的远端版本」：下一轮才知道远端有没有更新。
                remoteVersion = remotePlan.version ?: 0,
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
     * 采纳远端镜像（**不推 PUT**）。
     *
     * 用于「远端更新、而本机没有待推编辑」的情况：
     * 本机只是**落后**，拿它那份去覆盖远端就是多设备「乒乓」的根源。
     *
     * ⚠️ **参考照片要按药名找回来**：照片只在本机，远端不知道它长什么样；
     * 直接覆盖等于**把参考照片弄丢**——这味药就再也核不了了。
     */
    private fun adoptRemote(
        plan: LocalPlanEntity,
        remote: RemotePlanSnapshot,
    ): LocalPlanEntity = plan.copy(
        title = remote.title,
        time = LocalDbOps.normalizeTime(remote.time),
        // 重复规则也要跟着换：`copy` 不写这个字段
        // 就等于把它抹回默认值「每天」。
        // 远端没这个字段（老后端）时保留本地那份。
        repeat = remote.repeat ?: plan.repeat,
        // 参考照片只在本机，远端不知道它：直接覆盖等于
        // **把参考照片弄丢**——这味药就再也核不了了。
        // 按**药名**把本地的 photoPath 找回来。
        medicines = remote.medicines.map { remoteMedicine ->
            val photo = plan.medicines
                .firstOrNull { it.name == remoteMedicine.name }
                ?.photoPath
            if (photo != null) {
                remoteMedicine.copy(photoPath = photo)
            } else {
                remoteMedicine
            }
        },
        // 记住「我现在看到的远端版本」：下一轮才知道远端有没有更新。
        remoteVersion = remote.version ?: plan.remoteVersion,
    )

    /**
     * 远端是不是**比本机上次看到的更新**。
     *
     * 三个条件缺一不可：
     * - 远端有版本号（老后端没这个字段 → 不知道）；
     * - 本机**知道**自己上次看到的版本（`remoteVersion > 0`，
     *   0 = 老库/还没同步过 → 不知道）；
     * - 远端版本**更大**。
     *
     * ⚠️ **不知道的时候一律返回 false**：行为与今天完全一样
     * （推 PUT）。把「不知道」当成「远端更新」会让老库第一次同步就
     * 丢掉本机的内容——那不是修复，是新 bug。
     */
    fun remoteIsNewer(local: LocalPlanEntity, remote: RemotePlanSnapshot): Boolean {
        val remoteVersion = remote.version ?: return false
        if (local.remoteVersion <= 0) return false
        return remoteVersion > local.remoteVersion
    }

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

        // ⚠️ **身份键**（判的是「身份」，不是「内容」）：
        // 标题 + 规范化时刻 + 药物清单（两边都过投影，忽略只有本机有的参考照片）。
        //
        // ⚠️ **绝不能把 repeat 放进身份键**：
        // 认领判的是「这条是不是同一条计划」，而 repeat 是**内容**。
        // 拿了 repeat 比身份：本地待创建的是「每周一三五」，远端有一条
        // 标题/时间/药物完全相同但 repeat 是「每天」的 → 不认领 → 走 POST
        // → **建出第二条同名计划 → 两条都排闹钟 → 一天响两次 → 老人吃两次药**。
        // 「认领不比 repeat，对账要比 repeat」——这两件事语义不同，别混。
        val remoteByIdentity = remote.associateBy { it.identityKey() }

        return local.map { plan ->
        if (plan.remoteId != null || plan.syncState != PlanSyncState.PENDING_CREATE) {
            plan
        } else {
            val match = remoteByIdentity[plan.identityKey()]
                ?.takeIf { it.remoteId !in takenRemoteIds }
            if (match == null) {
                plan
            } else {
                plan.copy(
                    remoteId = match.remoteId,
                    syncState = PlanSyncState.SYNCED,
                    // 认领的也是"我看到的远端"：记下它的版本，
                    // 下一轮才知道远端有没有比这条更新。
                    remoteVersion = match.version ?: plan.remoteVersion,
                )
            }
        }
        }
    }

    /**
     * 计划的**身份键**：标题 + 规范化时刻 + 药物清单（过投影）。
     *
     * ⚠️ **不含 repeat**——理由见 [adoptMatchingRemote] 的注释。
     */
    private fun LocalPlanEntity.identityKey(): PlanIdentityKey = PlanIdentityKey(
        title = title,
        time = LocalDbOps.normalizeTime(time),
        medicines = medicines.map { it.syncComparable() },
    )

    /** 远端计划的身份键。字段与本地一致，药物也过同一个投影。 */
    private fun RemotePlanSnapshot.identityKey(): PlanIdentityKey = PlanIdentityKey(
        title = title,
        time = LocalDbOps.normalizeTime(time),
        medicines = medicines.map { it.syncComparable() },
    )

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
        var nextId = nextLocalId

        // `/records` 不带 plan_id：按**名称快照**反查本地计划。
        // 反查不到就挂到"未知计划"上——但那意味着本机算不出"这一顿吃没吃"，
        // 所以宁可按标题再兜一层（见 TodayPlanner.statusOf）。
        val localIdByTitle = plans.mapNotNull { plan ->
            plan.title.takeIf { it.isNotBlank() }?.let { it to plan.localId }
        }.toMap()

        // ⚠️ **用索引查找，不用线性扫**。
        //
        // 原来每条远端记录都要 `merged.firstOrNull { ... }` 扫一遍本地，
        // 而且追加用的是 `merged = merged + 新记录`——每次都**拷贝整个列表**。
        // 1000 条记录时是 50 万次拷贝 + 100 万次比较，每轮同步都跑一遍。
        //
        // 索引保留「**第一个**匹配的记录」这个语义（`firstOrNull` 就是这个意思）。
        val index = LinkedHashMap<RecordKey, LocalRecordEntity>()
        for (record in local) {
            index.putIfAbsent(record.recordKey(), record)
        }
        /** 这一轮导入的新记录（按遇到顺序追加到末尾）。 */
        val imported = mutableListOf<LocalRecordEntity>()
        /** 判定为「其实早就上传成功了」的记录：就地标成已同步。 */
        val toMarkSynced = mutableSetOf<Long>()
        /**
         * 远端已经确认完成、而本地还停在「待完成」的记录：
         * 采纳**远端的状态**（localId → 远端的状态与核对标记）。
         *
         * ⚠️ **只有已经同步过的记录才采纳**：待上传的那条还没推上去，
         * 远端那条是**另一条**记录（或根本没有）——采纳了就等于把本机的
         * 待上传记录改成"已完成"，这一顿就再也不会上传了。
         */
        val adoptedStatus = mutableMapOf<Long, Pair<DoseStatus, Boolean>>()

        for (group in remote) {
            for (remoteRecord in group.records) {
                val remoteTime = LocalDbOps.normalizeTime(remoteRecord.time)
                val key = RecordKey(group.date, remoteTime, remoteRecord.title)
                val existing = index[key]
                when {
                    existing == null -> {
                        val newRecord = LocalRecordEntity(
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
                        imported += newRecord
                        index[key] = newRecord
                    }

                    existing.syncState == RecordSyncState.PENDING_UPLOAD ->
                        // 其实已经上传过了：就地标记成已同步，别再推一遍。
                        toMarkSynced += existing.localId

                    remoteRecord.status.isCompleted ->
                        // 远端说这条**已完成**，本地还停在「待完成」→
                        // 采纳远端的状态（增量拉取让这个窗口更容易出现：
                        // 远端确认过了，本机这条还是 pending → 界面显示"待完成"，
                        // 老人会以为还没吃，可能再吃一次）。
                        //
                        // ⚠️ `verified` **只升不降**：远端没带核对信息时，
                        // 不能把本地的 true 抹成 false。
                        adoptedStatus[existing.localId] = Pair(
                            remoteRecord.status,
                            existing.verified || remoteRecord.verified,
                        )

                    else -> Unit
                }
            }
        }

        // ⚠️ **一次拼完**：原来每条都重建一次整个列表（O(n²) 的拷贝）。
        val merged = local.map { record ->
            val adopted = adoptedStatus[record.localId]
            when {
                adopted != null -> record.copy(
                    status = adopted.first,
                    verified = adopted.second,
                )

                record.localId in toMarkSynced ->
                    record.copy(syncState = RecordSyncState.SYNCED)

                else -> record
            }
        } + imported

        return RecordMerge(records = merged, nextLocalId = nextId)
    }

    /** 记录的**匹配键**：日期 + 规范化时刻 + 名称快照。 */
    private fun LocalRecordEntity.recordKey(): RecordKey = RecordKey(
        date = date,
        time = LocalDbOps.normalizeTime(time),
        title = titleSnapshot,
    )

    /** 导入的远端记录不知道属于哪个本地计划（`/records` 不带 plan_id）。 */
    const val UNKNOWN_PLAN_ID = UNKNOWN_PLAN_LOCAL_ID
}
