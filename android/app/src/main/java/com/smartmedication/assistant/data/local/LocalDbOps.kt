package com.smartmedication.assistant.data.local

import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.RepeatRule

/**
 * 新建一条计划的**结果**：改完的库 + **这一条**新计划的本地 id。
 *
 * 为什么要把 id 一起还手：调用方要的是"刚插入的那条"的 id
 * （新建完要跳到它、把它挂到界面上）。
 * 而"库里最大的 id"只是**恰好**等于它——`Reconciler` 导入远端行时
 * 也在用同一个 `nextLocalId` 计数器发号；以后一旦支持墓碑回收 id
 * 或插入到指定位置，"取最大的那个"就会**静默返回别的计划的 id**
 * → 新建的计划点开是别的计划。
 */
data class InsertPlanResult(
    val db: LocalDb,
    val localId: Long,
)

/**
 * 本地库的**纯函数** reducer。
 *
 * 全部是 `(旧库, 参数) -> 新库`，不碰文件、不碰时钟（`now` 一律从参数进来），
 * 所以能直接单测——本地优先最要紧的几条语义都钉在这里：
 *
 * - id 单调分配；
 * - 删计划留不留墓碑；
 * - 同一天同一条计划只有一条记录；
 * - 时间必须补零。
 */
object LocalDbOps {

    /**
     * 分配一个新的本地 id。
     *
     * 单调递增，不复用——旧 id 也许还留在别的记录里（计划被删后记录还在），
     * 复用会把历史记录指向别的计划。
     */
    fun allocateLocalId(db: LocalDb): Long = db.nextLocalId

    /**
     * 新建一条计划。
     *
     * 时间在这里**补零**：`"9:00"` 不补零会在挑"下一顿"时排到 `"10:00"` 后面
     * （客户端和后端都是按字符串比较挑的）。
     *
     * @param repeat 重复规则，默认「每天」。
     *
     * @return 改完的库 + **本次新插入的那条**的本地 id（见 [InsertPlanResult]）。
     */
    fun insertPlan(
        db: LocalDb,
        title: String,
        time: String,
        medicines: List<LocalMedicineEntity>,
        now: Long,
        repeat: RepeatRule = RepeatRule(),
    ): InsertPlanResult {
        val localId = allocateLocalId(db)
        val plan = LocalPlanEntity(
            localId = localId,
            remoteId = null,
            title = title,
            time = normalizeTime(time),
            medicines = medicines,
            syncState = PlanSyncState.PENDING_CREATE,
            updatedAt = now,
            repeat = repeat.normalized(),
        )
        return InsertPlanResult(
            db = db.copy(
                plans = db.plans + plan,
                nextLocalId = db.nextLocalId + 1,
            ),
            localId = localId,
        )
    }

    /**
     * 改一条计划。
     *
     * 同步状态：**还没推给后端**的（`remoteId == null`）继续保持 `PENDING_CREATE`
     * ——它本来就没在后端存在过，改完直接一次 `POST /plans` 推上去就行，
     * 先 `POST` 再 `PUT` 是白跑一趟。
     *
     * @param repeat 重复规则；**null = 沿用库里原来的那条**。
     *   用户只改一下时间也会走这里——要是这里默认成「每天」，
     *   一次改时间就把「每周一三五」悄悄抹成了「每天」。
     */
    fun updatePlan(
        db: LocalDb,
        localId: Long,
        title: String,
        time: String,
        medicines: List<LocalMedicineEntity>,
        now: Long,
        repeat: RepeatRule? = null,
    ): LocalDb {
        var found = false
        val plans = db.plans.map { plan ->
            if (plan.localId != localId) {
                plan
            } else {
                found = true
                plan.copy(
                    title = title,
                    time = normalizeTime(time),
                    medicines = medicines,
                    // **必须显式带上 repeat**：`copy` 不写这个字段就等于
                    // 把它抹回默认值「每天」。
                    repeat = (repeat ?: plan.repeat).normalized(),
                    syncState = if (plan.remoteId == null) {
                        PlanSyncState.PENDING_CREATE
                    } else {
                        PlanSyncState.PENDING_UPDATE
                    },
                    updatedAt = now,
                )
            }
        }
        return if (found) db.copy(plans = plans) else db
    }

    /**
     * 删一条计划。
     *
     * 两种删法，区别只在**后端有没有见过它**：
     *
     * - `remoteId == null`：后端从没见过，直接从本地消失，不留墓碑；
     * - `remoteId != null`：留一个 `PENDING_DELETE` **墓碑**（**必须保留 remoteId**），
     *   同步时才知道该 `DELETE` 后端的哪一条。同步成功后再把墓碑清掉。
     *
     * 顺带处理记录：**还没推给后端的**记录随计划一起扔掉
     * （计划都没了，这条记录永远传不上去，留着只是垃圾）；
     * **已经同步过的**记录留下——那是历史，删计划不该删历史
     * （对应后端 `records.plan_id` 可空 + `ON DELETE SET NULL` 的语义）。
     */
    fun deletePlan(db: LocalDb, localId: Long): LocalDb {
        val target = db.plans.firstOrNull { it.localId == localId } ?: return db

        val plans = if (target.remoteId == null) {
            db.plans.filterNot { it.localId == localId }
        } else {
            db.plans.map {
                if (it.localId == localId) {
                    it.copy(syncState = PlanSyncState.PENDING_DELETE)
                } else {
                    it
                }
            }
        }

        val records = db.records.filterNot {
            it.planLocalId == localId && it.syncState == RecordSyncState.PENDING_UPLOAD
        }

        return db.copy(plans = plans, records = records)
    }

    /**
     * 写入（或改写）一天的记录。
     *
     * **一天一个计划只有一条记录**：snooze 之后再 confirm 是**改写同一条**
     * （`op` 变 CONFIRM、状态变 COMPLETED），不是新加一条。
     */
    fun upsertRecord(db: LocalDb, record: LocalRecordEntity): LocalDb {
        val existing = db.records.firstOrNull {
            it.planLocalId == record.planLocalId && it.date == record.date
        }
        return if (existing == null) {
            db.copy(
                records = db.records + record.copy(localId = allocateLocalId(db)),
                nextLocalId = db.nextLocalId + 1,
            )
        } else {
            db.copy(
                records = db.records.map {
                    if (it.localId == existing.localId) {
                        // 已同步过的记录被本地改动覆盖时，要重新变成待上传。
                        record.copy(
                            localId = existing.localId,
                            syncState = RecordSyncState.PENDING_UPLOAD,
                            // **verified 只升不降**：要和后端的幂等语义对齐——
                            // 后端「重复 confirm 不覆盖已有的 verified」。
                            // 核对通过的记录不能被后来的重复确认抹掉；
                            // 而 snooze→confirm 时要从 false 变成 true。
                            verified = if (existing.op == RecordOp.CONFIRM) {
                                existing.verified
                            } else {
                                record.verified
                            },
                        )
                    } else {
                        it
                    }
                },
            )
        }
    }

    /**
     * 时间规范化：能补零就补零，非法时间原样保留。
     *
     * 非法时间（后端不校验 `time`）在界面上要显示「时间未设置」，
     * 不能在这里悄悄改成某个默认值——那是在替用户编一个时间。
     */
    fun normalizeTime(time: String): String = TimeFormat.normalize(time) ?: time
}
