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

    /**
     * 去抖计时用的 job。
     *
     * ⚠️ **它只管「还没开始的那一次」**。
     * 正在跑的那一轮不能被 `requestSync` 取消——
     * 取消它会让同步半途而废：已提交的部分不回滚，没跑的请求白跑，
     * 待同步项留在半截状态（「N 项待同步」一直挂着）。
     */
    private var debounceJob: Job? = null

    /**
     * **有同步正在跑**吗？
     *
     * 由 [syncOnce] 在自己内部置位/复位——这样无论 `syncOnce` 是被
     * `requestSync` 触发的，还是被直接调用（设置页「立即同步」、
     * 仪器测试），标志都准确。
     */
    @Volatile
    private var runningSync = false

    /** 跑完这一轮之后要不要再跑一轮（期间有人请求过）。 */
    private var syncRequestedWhileRunning = false

    /**
     * 上次**尝试**自动同步的时间（epoch millis）。
     *
     * ⚠️ **是「尝试」，不是「成功」**。
     *
     * 原来记的是「上次成功」——失败时不更新，于是节流完全失效：
     * 后端持续 500 时，老人每次回前台（`LifecycleResumeEffect`）都会重打一轮，
     * 而且**没有任何退避**，就是持续打。
     *
     * 记「尝试」之后：一轮失败 → 节流窗口内不再重打 → 窗口过后再试，
     * 失败次数越多退避越长（见 [backoffMillis]）。
     */
    private var lastAutoSyncAt: Long = 0L

    /** 连续失败了几次——用来算退避时长。 */
    private var consecutiveFailures: Int = 0

    /**
     * 请求一次同步（去抖）。
     *
     * 本地任何改动之后都调它：连点几下"保存"只会推一次。
     *
     * ⚠️ **只取消去抖计时，不取消正在跑的那一轮**：
     * 原来这里无条件 `cancel()` 掉 pendingJob——而 pendingJob 可能正是
     * **正在跑的那一轮**。取消会让它半途而废：已提交的部分不回滚，
     * 没跑完的请求白跑，待同步项留在半截状态（「N 项待同步」一直挂着）。
     *
     * 正在跑的时候来的请求不会丢：跑完之后**再跑一轮**（trailing 语义）。
     */
    fun requestSync(delayMillis: Long = DEBOUNCE_MILLIS) {
        // 正在跑 → 记下来，等这轮跑完再补一轮。
        if (runningSync) {
            syncRequestedWhileRunning = true
            return
        }
        // 还没开始的那一次 → 取消重排计时（连点几下"保存"只推一次）。
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(delayMillis)
            runSyncRound()
        }
    }

    /**
     * 跑一轮同步，跑完再决定要不要补一轮。
     *
     * 跑完之后如果期间又有人请求过（[syncRequestedWhileRunning]），就**再跑一轮**——
     * 那一次请求的内容不能被吃掉。
     */
    private suspend fun runSyncRound() {
        runCatching { syncOnce() }
        if (syncRequestedWhileRunning) {
            syncRequestedWhileRunning = false
            runSyncRound()
        }
    }

    /**
     * 请求一次同步，但**离上次尝试太近就跳过**。
     *
     * 回到前台时用：老人可能在 App 与别的 App 之间来回调十几次，
     * 每次都打后端既慢又没意义。
     *
     * ⚠️ **基准是「上次尝试」而不是「上次成功」**：失败时节流也要生效，
     * 否则后端持续 500 时就是持续打（见 [lastAutoSyncAt]）。
     */
    fun requestSyncThrottled(minIntervalMillis: Long = AUTO_SYNC_MIN_INTERVAL_MILLIS) {
        val now = System.currentTimeMillis()
        // ⚠️ **退避的时长不能短于节流窗口**：连续失败时要用更长的间隔，
        // 否则后端持续 500 时就是持续打（原来没有任何退避）。
        val effectiveInterval = maxOf(
            minIntervalMillis,
            backoffMillis(consecutiveFailures),
        )
        if (now - lastAutoSyncAt < effectiveInterval) return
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
        // ⚠️ **尝试**的时间，一进这一轮就记——失败也要算。
        // 记在成功之后的话，节流在失败时完全失效（后端持续 500 就是持续打）。
        lastAutoSyncAt = System.currentTimeMillis()
        // ⚠️ **「正在跑」的标志在这里设，不在 requestSync 里设**：
        // `syncOnce()` 可以被直接调用（设置页的「立即同步」、
        // 仪器测试、将来的手动同步），那条路上 requestSync 根本不知道有同步在跑，
        // 来的新请求就会打断它。
        runningSync = true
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
            //
            // ⚠️ **增量拉取**：只拉比游标新的记录（记录表只增不减，
            // 全量拉会随着时间越来越慢、越来越费流量）。
            // 老后端没有 `record_id` → `hasRecordId = false` → 永久全量。
            val recordsPage = api.fetchRecords(
                sinceRecordId = db.recordsCursor.takeIf { it > 0L },
                limit = RECORDS_PAGE_SIZE,
            )
            val remoteRecords = recordsPage.groups.map { it.toDomain() }
            val recordMerge = Reconciler.mergeRecords(
                local = db.records,
                remote = remoteRecords,
                plans = db.plans,
                nextLocalId = db.nextLocalId,
            )
            // ⚠️ **这一段先在内存里算，不落库**：等记录也推完了，
            // 「对账合并」与「推送标记」合成**一次**写。
            //
            // 原来这里写一次（合并），然后每推成功一条记录再写一次
            // ——10 条待上传的记录就是 10 次整库重写。
            var records = recordMerge.records
            /** 推成功的记录：localId。 */
            val syncedRecords = mutableSetOf<Long>()

            // 7) 推记录
            val recordOps = Reconciler.recordOps(records, db.plans)
            for (op in recordOps) {
                try {
                    if (op.confirm) {
                        api.confirm(op.remotePlanId, op.verified)
                    } else {
                        api.snooze(op.remotePlanId, op.delayMinutes ?: DEFAULT_SNOOZE_MINUTES)
                    }
                    syncedRecords += op.localId
                } catch (e: ApiException) {
                    problems += "上传服药记录失败：${e.message}"
                    if (isAlreadyConfirmed(e)) {
                        // 远端说"今天已经确认过"——其实早就传上去了，
                        // 就地标记成已同步，别再推一遍（后端对重复确认是幂等的，
                        // 但老反复推会让待同步计数一直降不下来）。
                        syncedRecords += op.localId
                    }
                }
            }

            // 8) **一次落库**：对账合并 + 推送标记。
            //
            // 走 [LocalMerge]：只动「这一轮算过、且用户没再改过」的行。
            // 用户在这期间新点的「已服用」原样保留——整表覆盖会把它抹掉，
            // 那条记录就再也不会上传（本地优先的地基）。
            if (recordMerge.records != db.records || syncedRecords.isNotEmpty()) {
                db = mergeRecords(
                    snapshot = db.records,
                    computed = records,
                    nextLocalId = recordMerge.nextLocalId,
                    alsoSync = syncedRecords,
                )
            }

            // ⚠️ **游标只在「真的合并进去了」之后才前进**：
            // 提前前进 = 那些记录永远拉不回来（老人再也看不到那几天的记录）。
            // 老后端没有 record_id → 不前进（永远全量）。
            if (recordsPage.hasRecordId && recordsPage.maxRecordId > db.recordsCursor) {
                db = local.mutate { current ->
                    current.copy(recordsCursor = recordsPage.maxRecordId)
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
            // ⚠️ **有项目失败也算这一轮失败**：那一项还留在 pending，
            // 下一次就要等更久（退避），别去猛打一个还没恢复的后端。
            if (error == null) {
                consecutiveFailures = 0
            } else {
                consecutiveFailures += 1
            }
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
            // 整轮崩了也是失败 → 退避加长，别去猛打一个还没恢复的后端。
            consecutiveFailures += 1
            SyncResult(pushedPlans = pushed, importedPlans = imported, error = message)
        } finally {
            // ⚠️ **无论怎么退出都要清标志**：漏清的话，
            // 之后的每一次 requestSync 都会以为「还有同步在跑」而永远推迟。
            runningSync = false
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
        // ⚠️ **带上 `include=medicines`**：后端会顺带把药物明细带回来，
        // N+1（列表 + 每条计划一次详情）就没了 ——
        // 5 台设备 × 10 条计划，从 65 次请求/轮降到 1 次。
        //
        // ⚠️ **老后端会忽略这个参数**（响应里没有 `medicines`）→
        // 那时**降级**回逐条拉详情（见下面）。
        val summaries = api.fetchPlans(includeMedicines = true)
        summaries.map { summary ->
            async {
                // ⚠️ **null 与空数组是两件事**：
                // null = 老后端没这个字段（要降级）；
                // 空数组 = 后端说"这条计划没有药物"（就是没有，别去拉详情）。
                val summaryMedicines = summary.medicines
                val detail = if (summaryMedicines == null) {
                    runCatching { api.fetchPlan(summary.planId) }.getOrNull()
                } else {
                    null
                }
                // 走映射层：契约的坑（note 可空、状态是裸字符串）在那儿被吸收掉。
                val plan = detail?.toDomain()
                // 两条来源的**类型不同**（DTO / 领域模型），但字段一样，
                // 所以分别映射成同一种远端快照里的药物。
                val remoteMedicines: List<LocalMedicineEntity> = if (summaryMedicines != null) {
                    summaryMedicines.map { dto ->
                        LocalMedicineEntity(
                            name = dto.name,
                            count = dto.count,
                            note = dto.note,
                            appearance = dto.appearance,
                        )
                    }
                } else {
                    plan?.medicines.orEmpty().map { medicine ->
                        LocalMedicineEntity(
                            name = medicine.name,
                            count = medicine.count,
                            note = medicine.note,
                            appearance = medicine.appearance,
                        )
                    }
                }
                RemotePlanSnapshot(
                    remoteId = summary.planId,
                    title = summary.title,
                    time = summary.time,
                    // **以列表里的 repeat 为准**：详情可能取不到（404 / 网络抖动），
                    // 重复规则只挂在详情上 → 快照里没有 → 每轮同步都判成漂移
                    // → 每 60 秒推一次 PUT，永远推不完（`appearance` 那个坑的同款）。
                    // 列表里没有（老后端压根没这个字段）才退到详情。
                    repeat = summary.repeat?.toDomain() ?: plan?.repeat,
                    // ⚠️ **外观描述必须一起带上**（上面映射时带了）：
                    // 漏了的话远端快照恒为 null，每轮同步都判成"远端漂移"→
                    // 转 PENDING_UPDATE → 每 60 秒推一次 PUT，永远推不完。
                    //
                    // ⚠️ **参考照片只在本机**，远端镜像里没有 → photoPath 保持 null。
                    // 比对时由 `syncComparable()` 投影忽略它（见 Reconciler）。
                    medicines = remoteMedicines,
                    // 版本号（乐观并发护栏）；老后端没这个字段 → null = 不知道。
                    version = summary.version,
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

    /**
     * 记录同理：增量写回，别把同步期间新点的「已服用」抹掉。
     *
     * @param alsoSync 推成功了、因此要标成「已同步」的记录（localId）。
     *   与对账合并**合成一次写**——原来每推成功一条就写一次盘。
     */
    private suspend fun mergeRecords(
        snapshot: List<com.smartmedication.assistant.data.local.LocalRecordEntity>,
        computed: List<com.smartmedication.assistant.data.local.LocalRecordEntity>,
        nextLocalId: Long = 0L,
        alsoSync: Set<Long> = emptySet(),
    ): LocalDb = local.mutate { current ->
        val merged = LocalMerge.mergeRecords(current, snapshot, computed, nextLocalId)
        if (alsoSync.isEmpty()) {
            merged
        } else {
            merged.copy(
                records = merged.records.map { record ->
                    if (record.localId in alsoSync) {
                        record.copy(syncState = RecordSyncState.SYNCED)
                    } else {
                        record
                    }
                }
            )
        }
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
        /**
         * 这一阶段要落库的行级变更。
         *
         * ⚠️ **阶段末尾才落库**（不是每成功一条就写一次）：
         * 每次 `local.mutate` 都是「解码整库 → 改 → 编码整库 → 原子替换整个文件」。
         * 10 条计划各写一次 = 写十次；老人点一次「已服用」，界面就卡十下
         * （每次写都触发首页那两条流各解一遍整库 JSON）。
         *
         * ⚠️ **但落库不能推到整轮结束**——那会破坏一条承重语义：
         * 「推成功后立刻落库」保证**后续对账看到的是更新后的本地状态**
         * （remoteId 已记下、syncState 已是 SYNCED）。
         * 若推迟到整轮末，用户在这期间改了那条计划 → 磁盘上 remoteId 还是 null
         * → 用户的编辑被标成「待创建」→ 下一轮再 POST 一次
         * → **建出第二条同名计划 → 两条都排闹钟 → 老人一天吃两次药**。
         *
         * 所以：**阶段内合并，阶段间保持顺序**。
         */
        val pending = PendingPlanWrites()

        // 新建
        for (plan in current.plans.filter { it.syncState == PlanSyncState.PENDING_CREATE }) {
            try {
                val remoteId = api.createPlan(
                    title = plan.title,
                    time = plan.time,
                    medicines = plan.medicines.map { it.toCreateDto() },
                    repeat = plan.repeat.toCreateDto(),
                )
                current = current.copyWithPlan(plan.localId) { p ->
                    p.copy(
                        remoteId = remoteId,
                        syncState = PlanSyncState.SYNCED,
                        // 新建的远端版本是 1（服务端从 1 开始数）。
                        remoteVersion = 1,
                    )
                }
                pending.markSynced(plan.localId, remoteId, remoteVersion = 1)
                remoteView.replacePlan(plan.localId, remoteId, plan, version = 1)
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
                // ⚠️ **base_version 用「这一轮看到的远端版本」**：
                // 服务端拿它做乐观并发——别的设备在这中间改过就拒绝，
                // 不让本机用落后的副本**静默覆盖**对方的新内容。
                //
                // 远端没有版本号（老后端）→ 不带这个字段 → 与今天完全一样。
                val baseVersion = remote.firstOrNull { it.remoteId == remoteId }?.version
                val result = api.updatePlan(
                    planId = remoteId,
                    title = plan.title,
                    time = plan.time,
                    medicines = plan.medicines.map { it.toCreateDto() },
                    repeat = plan.repeat.toCreateDto(),
                    baseVersion = baseVersion,
                )
                current = current.copyWithPlan(plan.localId) { p ->
                    p.copy(
                        syncState = PlanSyncState.SYNCED,
                        // 记住「我看到的远端版本」：下一轮才知道远端有没有更新。
                        remoteVersion = result.version ?: p.remoteVersion,
                    )
                }
                pending.markSynced(
                    plan.localId,
                    remoteId,
                    remoteVersion = result.version ?: baseVersion?.plus(1),
                )
                remoteView.replacePlan(
                    plan.localId,
                    remoteId,
                    plan,
                    version = result.version ?: baseVersion?.plus(1),
                )
                pushed++
            } catch (e: ApiException) {
                problems += "修改「${plan.title}」失败：${e.message}"
                if (isRemoteGone(e)) {
                    // 远端已经没有这条计划了（别处删的）。本地是权威 → 改成重建。
                    current = current.copyWithPlan(plan.localId) { p ->
                        p.copy(remoteId = null, syncState = PlanSyncState.PENDING_CREATE)
                    }
                    pending.markNeedsRecreate(plan.localId)
                }
            }
        }

        // 删除
        for (plan in current.plans.filter { it.syncState == PlanSyncState.PENDING_DELETE }) {
            val remoteId = plan.remoteId ?: continue
            try {
                api.deletePlan(remoteId)
                // 墓碑同步完了就清掉；记录留着（那是历史）。
                current = current.copy(
                    plans = current.plans.filterNot { it.localId == plan.localId }
                )
                pending.remove(plan.localId)
                remoteView.removeByRemoteId(remoteId)
                pushed++
            } catch (e: ApiException) {
                if (isRemoteGone(e)) {
                    // 远端已经没了，删除其实已经完成：把墓碑清掉，
                    // 否则这条计划会永远卡在"待删除"，同步永远停在这儿。
                    current = current.copy(
                        plans = current.plans.filterNot { it.localId == plan.localId }
                    )
                    pending.remove(plan.localId)
                } else {
                    problems += "删除「${plan.title}」失败：${e.message}"
                }
            }
        }

        // ⚠️ **阶段末尾落库**：后面的对账要看到更新后的本地状态。
        if (!pending.isEmpty()) {
            current = local.mutate { pending.applyTo(it) }
        }

        return PushResult(db = current, pushed = pushed, remote = remoteView.toList())
    }

    /** 还有多少项没推给后端。 */
    private fun pendingCount(db: LocalDb): Int =
        db.plans.count { it.syncState != PlanSyncState.SYNCED } +
            db.records.count { it.syncState == RecordSyncState.PENDING_UPLOAD }

    companion object {
        /**
         * 一轮最多拉多少条服药记录。
         *
         * ⚠️ **LIMIT 必须按 `record_id` 取**（服务端就是这么做的）：
         * 按日期取会跳过中间的记录 —— 游标一前进就永远漏了。
         */
        const val RECORDS_PAGE_SIZE = 500

        /** 本地改动后的去抖窗口：连点几下"保存"只推一次。 */
        const val DEBOUNCE_MILLIS = 800L

        /** 自动同步之间的最小间隔：回到前台时别每次都打后端。 */
        const val AUTO_SYNC_MIN_INTERVAL_MILLIS = 60_000L

        /** 退避的起始档位（毫秒）。 */
        const val BACKOFF_BASE_MILLIS = 60_000L

        /** 退避的封顶档位（毫秒）——再久老人就等不到同步了。 */
        const val BACKOFF_MAX_MILLIS = 15 * 60_000L

        /**
         * 连续失败 [failures] 次之后的退避时长（毫秒）。
         *
         * 指数退避：60s → 120s → 240s → …，封顶 15 分钟。
         *
         * ⚠️ **封顶是必须的**：没有封顶的话，失败次数一多，
         * 间隔会长到「老人的计划永远同步不上去」——
         * 那比同步慢更糟（本地虽然还是权威，但远端镜像就永远落后了）。
         *
         * 纯函数，好让 JVM 单测直接测。
         */
        fun backoffMillis(failures: Int): Long {
            if (failures <= 0) return 0L
            // 指数先封顶再移位，避免 `1L shl 63` 溢出成负数。
            val exponent = minOf(failures - 1, 20)
            val scaled = BACKOFF_BASE_MILLIS shl exponent
            return minOf(scaled, BACKOFF_MAX_MILLIS)
        }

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

/**
 * 「推计划」这一个阶段里待落库的行级变更。
 *
 * ⚠️ **只合并同一个阶段内的写**：见 [SyncEngine.pushPlans] 的注释——
 * 跨阶段推迟会破坏「推成功后立刻落库」那条承重语义
 * （可能导致建出第二条同名计划 → 两条都排闹钟 → 老人一天吃两次药）。
 */
private class PendingPlanWrites {

    /**
     * 推成功的计划：localId → (远端 id, 同步状态, 远端版本)。
     *
     * ⚠️ **远端版本也要一起落库**：只落前两项的话，本地记的
     * 「我看到的远端版本」会停在旧值 → 下一轮对账以为远端更新过
     * → 判成漂移 → **又推一次 PUT**（每轮两次 PUT 的老毛病）。
     */
    private val synced = mutableMapOf<Long, SyncedPlan>()

    /** 要从库里删掉的计划（墓碑同步完了）。 */
    private val removed = mutableSetOf<Long>()

    /** 一条推成功的计划：远端 id + 同步状态 + 远端版本。 */
    private data class SyncedPlan(
        val remoteId: Int?,
        val syncState: PlanSyncState,
        /** 推完之后远端的版本号；null = 不知道（老后端没有版本号）。 */
        val remoteVersion: Int?,
    )

    fun markSynced(localId: Long, remoteId: Int?, remoteVersion: Int? = null) {
        synced[localId] = SyncedPlan(
            remoteId = remoteId,
            syncState = PlanSyncState.SYNCED,
            remoteVersion = remoteVersion,
        )
    }

    /** 远端已经没了 → 远端 id 作废，改成「待创建」下一轮重建。 */
    fun markNeedsRecreate(localId: Long) {
        synced[localId] = SyncedPlan(
            remoteId = null,
            syncState = PlanSyncState.PENDING_CREATE,
            remoteVersion = null,
        )
    }

    fun remove(localId: Long) {
        removed += localId
    }

    fun isEmpty(): Boolean = synced.isEmpty() && removed.isEmpty()

    /**
     * 应用到一个库上（纯函数，好让单测直接测）。
     *
     * ⚠️ **只改指定的行**：别的行原样保留——
     * 同步期间用户改过的东西不能被这一轮的结果抹掉。
     */
    fun applyTo(db: LocalDb): LocalDb {
        var result = db
        if (synced.isNotEmpty()) {
            result = result.copy(
                plans = result.plans.map { plan ->
                    val update = synced[plan.localId] ?: return@map plan
                    // ⚠️ **remoteId 是 null 时要真的清掉**（不是「保留原来的」）：
                    // 「远端已经没了」那条路的语义就是**远端 id 作废**——
                    // 留着旧 id 的话，下一轮 `PUT /plans/{旧id}` 会一直失败，
                    // 那条计划就永远卡在「待更新」。
                    plan.copy(
                        remoteId = update.remoteId,
                        syncState = update.syncState,
                        // 远端版本：null = 不知道 → 保留本地原来那份。
                        remoteVersion = update.remoteVersion ?: plan.remoteVersion,
                    )
                }
            )
        }
        if (removed.isNotEmpty()) {
            result = result.copy(
                plans = result.plans.filterNot { it.localId in removed }
            )
        }
        return result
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
/**
 * 推完之后更新远端视图里的那条计划（让后面的对账看到"推上去的样子"）。
 *
 * @param version 推完之后远端的版本号（改了就是 +1；新建是 1）。
 *   ⚠️ **必须更新**：不改的话，远端视图里留着旧版本，
 *   下一轮对账会以为"远端没更新过" → 又判成漂移 → 又推一次 PUT。
 */
private fun MutableList<RemotePlanSnapshot>.replacePlan(
    localId: Long,
    remoteId: Int,
    plan: LocalPlanEntity,
    version: Int? = null,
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
        version = version,
    )
    if (index >= 0) set(index, snapshot) else add(snapshot)
}

private fun MutableList<RemotePlanSnapshot>.removeByRemoteId(remoteId: Int) {
    removeAll { it.remoteId == remoteId }
}
