package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalDb
import com.smartmedication.assistant.data.local.LocalDbGateway
import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.remote.MedicineCreateDto
import com.smartmedication.assistant.data.remote.RepeatRuleDto
import com.smartmedication.assistant.data.repo.toDomain
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 同步状态（设置页与首页的提示条要显示它）。
 */
data class SyncStatus(
    /** 还有多少项没推给后端。 */
    val pendingCount: Int = 0,
    /** 上次同步成功的时间（epoch millis）。 */
    val lastSyncAtMillis: Long? = null,
    /** 上次失败的原因（原样透出，ApiException 的文案本来就是给人看的）。 */
    val lastError: String? = null,
    val running: Boolean = false,
)

/**
 * 同步引擎：把本地库推给后端，并把后端的变化拉回来。
 *
 * **本地是权威，远端是镜像。** 引擎只做两件事：
 * 1. 把本地的待同步项推上去；
 * 2. 把远端独有的东西拉下来（导入）。
 *
 * `syncOnce()` 的顺序是有讲究的：
 *
 * 1. 读本地库；
 * 2. **拉远端计划**（`GET /plans` + 并行 `GET /plans/{id}`）；
 * 3. **认领**（`adoptMatchingRemote`）——本地标着"没推上去"、但远端已经有
 *    一模一样的计划时，说明上次的 POST 其实落地了，补上 remoteId 就好，
 *    别再建一个；
 * 4. **推计划**（新建 → 修改 → 删除，每个成功立刻落库）；
 * 5. **对账**（导入远端独有的计划、发现远端漂移），对账产生的操作**真的执行**；
 * 6. **拉远端记录**；
 * 7. **推记录**（计划还没同步的记录**等下一轮**，后端按 plan_id 认计划）。
 *
 * 第 2 步在第 4 步之前，是因为"认领"必须先看见远端；
 * 否则崩溃窗口里会建出一个一模一样的重复计划。
 *
 * ## 三条不许破的规矩
 *
 * - **写回必须是增量的**。一轮同步要拉 N 次网络请求，这期间用户可能又改了计划、
 *  又点了「已服用」。写回时只动"这一轮算过、且用户没再改过"的那些行，
 *  其余原样保留——整表覆盖会把用户这几秒的操作**抹掉**。
 * - **一项失败不能拖死整轮**。后端对业务失败也是抛异常（HTTP 200 + `success:false`），
 *   一项失败就中止整轮的话，这条记录会永远卡住，后面的记录再也传不上去。
 * - **远端已经没了的，就地收敛**。远端计划被别处删了还一直 `PUT`，
 *   同步会永久失败；本地是权威，那就改成"重新建一个"。
 */
class SyncEngine(
    private val api: ApiClient,
    /**
     * 本地库。
     *
     * 依赖 [LocalDbGateway] 而不是具体的 [LocalStore]：LocalStore 依赖
     * DataStore 与 Context，JVM 单测里起不来。这个引擎是唯一需要在单测里
     * 整轮跑起来的编排层——那三条不许破的规矩全靠它钉住。
     */
    private val local: LocalDbGateway,
    private val scope: CoroutineScope,
    /**
     * 同步之后本地计划变了要重排闹钟（由 `AppContainer` 提供）。
     *
     * **导入的计划也必须排上闹钟**：从后端导入的计划如果不排闹钟，
     * 就等于"看得见、却不会响"——对服药 App 来说这是最不能接受的失败。
     */
    private val onPlansChanged: suspend () -> Unit,
) {

    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** 保证同一时刻只有一轮同步在跑。 */
    private val mutex = Mutex()

    private var pendingJob: Job? = null

    /** 上次**自动**同步成功的时间（手动同步不计入，也不清节流）。 */
    private var lastAutoSyncAt: Long = 0L

    /**
     * 请求一次同步（去抖）。
     *
     * 本地任何改动之后都调它：连点几下"保存"只会推一次。
     */
    fun requestSync(delayMillis: Long = DEBOUNCE_MILLIS) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(delayMillis)
            runCatching { syncOnce() }
        }
    }

    /**
     * 请求一次同步，但**离上次自动同步太近就跳过**。
     *
     * 回到前台时用：老人可能在 App 与别的 App 之间来回调十几次，
     * 每次都打后端既慢又没意义。
     */
    fun requestSyncThrottled(minIntervalMillis: Long = AUTO_SYNC_MIN_INTERVAL_MILLIS) {
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncAt < minIntervalMillis) return
        requestSync()
    }

    /**
     * 跑一轮完整同步。
     *
     * 任何一步失败都**中止本轮**，但**已经成功的操作不回退**：
     * 没同步上的项保持 pending，下一轮自动重试。
     */
    suspend fun syncOnce(): SyncResult = mutex.withLock {
        _status.value = _status.value.copy(running = true)
        var pushed = 0
        var imported = 0
        /** 逐项收集的错误：单项失败不该让整轮停下来，但要让人看得见。 */
        val problems = mutableListOf<String>()
        try {
            // 1) 读本地库
            var db = local.snapshot()

            // 2) 拉远端计划
            val remote = fetchRemotePlans()

            // 3) 认领
            val adopted = Reconciler.adoptMatchingRemote(db.plans, remote)
            if (adopted != db.plans) {
                db = mergePlans(snapshot = db.plans, computed = adopted)
            }

            // 4) 推计划
            val pushResult = pushPlans(db, remote, problems)
            pushed += pushResult.pushed
            db = pushResult.db

            // 5) 对账：导入远端独有的计划、发现远端漂移
            val reconciliation = Reconciler.reconcile(
                local = db.plans,
                remote = pushResult.remote,
                nextLocalId = db.nextLocalId,
            )
            if (reconciliation.plans != db.plans || reconciliation.nextLocalId != db.nextLocalId) {
                db = mergePlans(
                    snapshot = db.plans,
                    computed = reconciliation.plans,
                    nextLocalId = reconciliation.nextLocalId,
                )
                // 对账产生的操作（远端已删 → 重建；远端漂移 → 覆盖）**必须真的执行**，
                // 否则那条计划在本机一直显示、后端却永远没有。
                if (reconciliation.ops.isNotEmpty()) {
                    val second = pushPlans(db, pushResult.remote, problems)
                    pushed += second.pushed
                    db = second.db
                }
            }
            imported = reconciliation.importedPlanIds.size

            // 导入的计划是"新"出现在本地的：必须重排闹钟，否则它们不会响。
            if (imported > 0 || pushed > 0) {
                onPlansChanged()
            }

            // 6) 拉远端记录
            val remoteRecords = api.fetchRecords().map { it.toDomain() }
            val recordMerge = Reconciler.mergeRecords(
                local = db.records,
                remote = remoteRecords,
                plans = db.plans,
                nextLocalId = db.nextLocalId,
            )
            if (recordMerge.records != db.records) {
                db = mergeRecords(
                    snapshot = db.records,
                    computed = recordMerge.records,
                    nextLocalId = recordMerge.nextLocalId,
                )
            }

            // 7) 推记录
            val recordOps = Reconciler.recordOps(db.records, db.plans)
            for (op in recordOps) {
                try {
                    if (op.confirm) {
                        api.confirm(op.remotePlanId, op.verified)
                    } else {
                        api.snooze(op.remotePlanId, op.delayMinutes ?: DEFAULT_SNOOZE_MINUTES)
                    }
                    markRecordSynced(op.localId)
                } catch (e: ApiException) {
                    problems += "上传服药记录失败：${e.message}"
                    if (isAlreadyConfirmed(e)) {
                        // 远端说"今天已经确认过"——其实早就传上去了，
                        // 就地标记成已同步，别再推一遍（后端对重复确认是幂等的，
                        // 但老反复推会让待同步计数一直降不下来）。
                        markRecordSynced(op.localId)
                    }
                }
            }

            val finalDb = local.snapshot()
            val error = if (problems.isEmpty()) null else problems.joinToString("；")
            _status.value = SyncStatus(
                pendingCount = pendingCount(finalDb),
                lastSyncAtMillis = System.currentTimeMillis(),
                lastError = error,
                running = false,
            )
            lastAutoSyncAt = System.currentTimeMillis()
            SyncResult(pushedPlans = pushed, importedPlans = imported, error = error)
        } catch (e: CancellationException) {
            // 被取消不是"同步失败"：不该在界面上留下一条吓人的错误。
            _status.value = _status.value.copy(running = false)
            throw e
        } catch (e: Exception) {
            // 失败就停在这里：剩下的项保持 pending，下一轮再试。
            val message = e.message ?: "同步失败"
            val finalDb = runCatching { local.snapshot() }.getOrNull()
            _status.value = _status.value.copy(
                pendingCount = finalDb?.let { pendingCount(it) } ?: 0,
                lastError = message,
                running = false,
            )
            SyncResult(pushedPlans = pushed, importedPlans = imported, error = message)
        }
    }

    // ---------- 内部实现 ----------

    /**
     * 拉远端的全部计划（含药物明细）。
     *
     * `GET /plans` 只返回 id/title/time，看不到药物改动，所以要再拉一次详情——
     * 和以前拉闹钟快照的成本一样。详情是**并行**拉的：计划少，串行会白等。
     */
    private suspend fun fetchRemotePlans(): List<RemotePlanSnapshot> = coroutineScope {
        val summaries = api.fetchPlans()
        summaries.map { summary ->
            async {
                val detail = runCatching { api.fetchPlan(summary.planId) }.getOrNull()
                // 走映射层：契约的坑（note 可空、状态是裸字符串）在那儿被吸收掉。
                val plan = detail?.toDomain()
                RemotePlanSnapshot(
                    remoteId = summary.planId,
                    title = summary.title,
                    time = summary.time,
                    // **以列表里的 repeat 为准**：详情可能取不到（404 / 网络抖动），
                    // 重复规则只挂在详情上 → 快照里没有 → 每轮同步都判成漂移
                    // → 每 60 秒推一次 PUT，永远推不完（`appearance` 那个坑的同款）。
                    // 列表里没有（老后端压根没这个字段）才退到详情。
                    repeat = summary.repeat?.toDomain() ?: plan?.repeat,
                    medicines = plan?.medicines.orEmpty().map {
                        // **外观描述必须一起带上**：漏了的话远端快照恒为 null，
                        // 每轮同步都判成"远端漂移"→ 转 PENDING_UPDATE →
                        // 每 60 秒推一次 PUT，永远推不完。
                        LocalMedicineEntity(
                            name = it.name,
                            count = it.count,
                            note = it.note,
                            appearance = it.appearance,
                            // **参考照片只在本机**，远端镜像里没有 → photoPath 保持 null。
                            // 比对时由 `syncComparable()` 投影忽略它（见 Reconciler）。
                        )
                    },
                )
            }
        }.awaitAll()
    }

    /**
     * 把对账结果**增量**写回本地库（规则见 [LocalMerge]）。
     */
    private suspend fun mergePlans(
        snapshot: List<LocalPlanEntity>,
        computed: List<LocalPlanEntity>,
        nextLocalId: Long = 0L,
    ): LocalDb = local.mutate { current ->
        LocalMerge.mergePlans(current, snapshot, computed, nextLocalId)
    }

    /** 记录同理：增量写回，别把同步期间新点的「已服用」抹掉。 */
    private suspend fun mergeRecords(
        snapshot: List<com.smartmedication.assistant.data.local.LocalRecordEntity>,
        computed: List<com.smartmedication.assistant.data.local.LocalRecordEntity>,
        nextLocalId: Long = 0L,
    ): LocalDb = local.mutate { current ->
        LocalMerge.mergeRecords(current, snapshot, computed, nextLocalId)
    }

    private data class PushResult(
        val db: LocalDb,
        val pushed: Int,
        /** 推送之后的远端视图（刚推上去的计划，内容已经变了）。 */
        val remote: List<RemotePlanSnapshot>,
    )

    /**
     * 推计划：新建 → 修改 → 删除。
     *
     * **每个成功立刻落库**：中途失败时，已经推上去的部分不用重推。
     * **每一项单独兜住**：一项失败不能连累后面的项。
     */
    private suspend fun pushPlans(
        db: LocalDb,
        remote: List<RemotePlanSnapshot>,
        problems: MutableList<String>,
    ): PushResult {
        var current = db
        var pushed = 0
        val remoteView = remote.toMutableList()

        // 新建
        for (plan in current.plans.filter { it.syncState == PlanSyncState.PENDING_CREATE }) {
            try {
                val remoteId = api.createPlan(
                    title = plan.title,
                    time = plan.time,
                    medicines = plan.medicines.map { it.toCreateDto() },
                    repeat = plan.repeat.toCreateDto(),
                )
                current = local.mutate { it.copyWithPlan(plan.localId) { p ->
                    p.copy(remoteId = remoteId, syncState = PlanSyncState.SYNCED)
                } }
                remoteView.replacePlan(plan.localId, remoteId, plan)
                pushed++
            } catch (e: ApiException) {
                problems += "新建「${plan.title}」失败：${e.message}"
                // 保持待创建，下一轮再试。
            }
        }

        // 修改
        for (plan in current.plans.filter { it.syncState == PlanSyncState.PENDING_UPDATE }) {
            val remoteId = plan.remoteId ?: continue
            try {
                api.updatePlan(
                    planId = remoteId,
                    title = plan.title,
                    time = plan.time,
                    medicines = plan.medicines.map { it.toCreateDto() },
                    repeat = plan.repeat.toCreateDto(),
                )
                current = local.mutate { it.copyWithPlan(plan.localId) { p ->
                    p.copy(syncState = PlanSyncState.SYNCED)
                } }
                remoteView.replacePlan(plan.localId, remoteId, plan)
                pushed++
            } catch (e: ApiException) {
                problems += "修改「${plan.title}」失败：${e.message}"
                if (isRemoteGone(e)) {
                    // 远端已经没有这条计划了（别处删的）。本地是权威 → 改成重建。
                    current = local.mutate { it.copyWithPlan(plan.localId) { p ->
                        p.copy(remoteId = null, syncState = PlanSyncState.PENDING_CREATE)
                    } }
                }
            }
        }

        // 删除
        for (plan in current.plans.filter { it.syncState == PlanSyncState.PENDING_DELETE }) {
            val remoteId = plan.remoteId ?: continue
            try {
                api.deletePlan(remoteId)
                // 墓碑同步完了就清掉；记录留着（那是历史）。
                current = local.mutate { db0 ->
                    db0.copy(plans = db0.plans.filterNot { it.localId == plan.localId })
                }
                remoteView.removeByRemoteId(remoteId)
                pushed++
            } catch (e: ApiException) {
                if (isRemoteGone(e)) {
                    // 远端已经没了，删除其实已经完成：把墓碑清掉，
                    // 否则这条计划会永远卡在"待删除"，同步永远停在这儿。
                    current = local.mutate { db0 ->
                        db0.copy(plans = db0.plans.filterNot { it.localId == plan.localId })
                    }
                } else {
                    problems += "删除「${plan.title}」失败：${e.message}"
                }
            }
        }

        return PushResult(db = current, pushed = pushed, remote = remoteView.toList())
    }

    private suspend fun markRecordSynced(localRecordId: Long) {
        local.mutate { db ->
            db.copy(
                records = db.records.map {
                    if (it.localId == localRecordId) {
                        it.copy(syncState = RecordSyncState.SYNCED)
                    } else {
                        it
                    }
                },
            )
        }
    }

    /** 还有多少项没推给后端。 */
    private fun pendingCount(db: LocalDb): Int =
        db.plans.count { it.syncState != PlanSyncState.SYNCED } +
            db.records.count { it.syncState == RecordSyncState.PENDING_UPLOAD }

    companion object {
        /** 本地改动后的去抖窗口：连点几下"保存"只推一次。 */
        const val DEBOUNCE_MILLIS = 800L

        /** 自动同步之间的最小间隔：回到前台时别每次都打后端。 */
        const val AUTO_SYNC_MIN_INTERVAL_MILLIS = 60_000L

        /** 稍后提醒没记分钟数时的兜底。 */
        const val DEFAULT_SNOOZE_MINUTES = 10

        /**
         * 远端说"这条计划不存在"了吗？
         *
         * HTTP 200 + `success:false` 才是业务拒绝（`statusCode == 200`）；
         * 连不上（statusCode 为 null）与 5xx 是服务端/网络问题，那两种**不该**
         * 改本地状态——改了就把"暂时没连上"当成"对方删了"。
         */
        private fun isRemoteGone(error: ApiException): Boolean =
            error.statusCode == 200 && error.message.contains("不存在")

        /** 远端说"今天已经确认过服药"了吗？（后端对重复确认/已确认后的稍后提醒） */
        private fun isAlreadyConfirmed(error: ApiException): Boolean =
            error.statusCode == 200 && error.message.contains("已经确认过")
    }
}

/** 一轮同步的结果。 */
data class SyncResult(
    val pushedPlans: Int = 0,
    val importedPlans: Int = 0,
    val error: String? = null,
)

/** 改一条计划（找不到就原样返回）。 */
private fun LocalDb.copyWithPlan(
    localId: Long,
    transform: (LocalPlanEntity) -> LocalPlanEntity,
): LocalDb = copy(
    plans = plans.map { if (it.localId == localId) transform(it) else it },
)

private fun LocalMedicineEntity.toCreateDto(): MedicineCreateDto =
    MedicineCreateDto(
        name = name,
        count = count,
        note = note.orEmpty(),
        appearance = appearance.orEmpty(),
    )

/**
 * 本地的重复规则 → 请求体里的 `repeat`。
 *
 * 先归一化再发：本地可能是「三五周一」，后端会自己去重排序，
 * 但发归一化后的形态能保证两边是同一条规则（省掉一次无谓的漂移判定）。
 */
private fun RepeatRule.toCreateDto(): RepeatRuleDto {
    val normalized = normalized()
    return RepeatRuleDto(
        type = normalized.type.wire,
        daysOfWeek = normalized.daysOfWeek.sorted(),
        intervalDays = normalized.intervalDays,
        startDate = normalized.startDate,
        endDate = normalized.endDate,
    )
}

/** 刚推上去的计划：远端视图里也要换成新内容（否则会被当成"远端漂移"再推一遍）。 */
private fun MutableList<RemotePlanSnapshot>.replacePlan(
    localId: Long,
    remoteId: Int,
    plan: LocalPlanEntity,
) {
    val index = indexOfFirst { it.remoteId == remoteId }
    val snapshot = RemotePlanSnapshot(
        remoteId = remoteId,
        title = plan.title,
        time = plan.time,
        medicines = plan.medicines,
        // **重复规则必须一起带上**：漏了这里 = 推完之后本地有规则、远端视图里没有
        // → 每轮同步都判成远端漂移 → 每 60 秒推一次 PUT，永远推不完
        // （`appearance` 那个 bug 的第三次重演）。
        repeat = plan.repeat,
    )
    if (index >= 0) set(index, snapshot) else add(snapshot)
}

private fun MutableList<RemotePlanSnapshot>.removeByRemoteId(remoteId: Int) {
    removeAll { it.remoteId == remoteId }
}
