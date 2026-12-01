package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.local.LocalDbOps
import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.data.local.LocalStore
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import kotlinx.coroutines.flow.Flow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 仓库层：**本地优先**——读本地库、写本地库，同步交给 `SyncEngine`。
 *
 * 以前这里是"后端是唯一事实来源，这里不缓存"；现在本地库才是事实来源，
 * 后端降级成镜像（见 `data/sync/`）。
 *
 * 写操作**先落本地、立刻生效**，再由 [onPlansChanged] 触发重排闹钟与同步。
 * 顺序不能反：先推后端的话，断网时用户的修改就丢了。
 */
/**
 * 计划表单需要的**窄接口**。
 *
 * 表单只用「新建 / 修改计划」这两件事。抽成接口是为了能在 JVM 单测里换掉真仓库——
 * 真仓库底下是 LocalStore，要一个真的 Android Context 才起得来。
 */
interface PlanFormRepository {
    /** 按本地 id 找一条计划；不在返回 null。 */
    suspend fun plan(localId: Long): LocalPlan?

    /** 新建计划，返回本地 id。 */
    suspend fun createPlan(
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ): Long

    /** 改计划。 */
    suspend fun updatePlan(
        localId: Long,
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    )
}

/**
 * 计划列表页需要的**窄接口**。
 *
 * 只抽「读计划」与「删计划」这两件事：列表页用不到别的。
 * 抽成接口是为了能在 JVM 单测里换掉真仓库——真仓库底下是 LocalStore，
 * 要一个真的 Android Context 才起得来。
 */
interface PlanListSource {
    /** 计划列表（不含墓碑）。 */
    fun plans(): Flow<List<LocalPlan>>

    /** 删一条计划。 */
    suspend fun deletePlan(localId: Long)
}

/**
 * 服药记录页需要的**窄接口**（只读）。
 *
 * 写记录走 [RecordRepository]，这里只管读。
 */
interface RecordsSource {
    /** 服药记录。 */
    fun records(): Flow<List<LocalDoseRecord>>
}

class PlanRepository(
    private val local: LocalStore,
    /** 计划变了要重排闹钟 + 请求同步（由 `AppContainer` 提供）。 */
    private val onPlansChanged: suspend () -> Unit,
) : PlanFormRepository, PlanListSource {

    /** 计划列表（不含墓碑）。 */
    override fun plans(): Flow<List<LocalPlan>> = local.plans

    override suspend fun plan(localId: Long): LocalPlan? = local.plan(localId)

    /** 新建计划，返回本地 id。 */
    override suspend fun createPlan(
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ): Long {
        // id 由库分配。**用 insertPlan 还回来的 id**：那是"本次新插入的那条"的 id。
        // 「取库里最大的 id」只是**恰好**相等——Reconciler 也在用同一个计数器发号，
        // 以后一旦回收 id 或按位置插入，就会静默返回别的计划的 id。
        var localId = 0L
        local.mutate { db ->
            val inserted = LocalDbOps.insertPlan(
                db = db,
                title = title,
                time = time,
                medicines = medicines.map { it.toEntity() },
                now = System.currentTimeMillis(),
                repeat = repeat,
            )
            localId = inserted.localId
            inserted.db
        }
        onPlansChanged()
        return localId
    }

    /** 改计划。 */
    override suspend fun updatePlan(
        localId: Long,
        title: String,
        time: String,
        medicines: List<LocalMedicine>,
        repeat: RepeatRule,
    ) {
        local.mutate { db ->
            LocalDbOps.updatePlan(
                db = db,
                localId = localId,
                title = title,
                time = time,
                medicines = medicines.map { it.toEntity() },
                now = System.currentTimeMillis(),
                repeat = repeat,
            )
        }
        onPlansChanged()
    }

    /** 删计划。后端见过的会留一个墓碑，等同步时删掉远端那条。 */
    override suspend fun deletePlan(localId: Long) {
        local.mutate { db -> LocalDbOps.deletePlan(db, localId) }
        onPlansChanged()
    }
}

/** 服药记录：只读本地库（写走 [RecordRepository]）。 */
class RecordsRepository(private val local: LocalStore) : RecordsSource {

    override fun records(): Flow<List<LocalDoseRecord>> = local.records
}

/**
 * 写服药记录。
 *
 * 记录**先落本地**：用户点了「已服用」，界面立刻变成"已完成"，
 * 不用等网络。没网时这条记录会保持"待上传"，等下一轮同步补上去。
 */
class RecordRepository(
    private val local: LocalStore,
    /** 记录变了要请求一次同步（由 `AppContainer` 提供）。 */
    private val onRecordsChanged: suspend () -> Unit,
) {

    /** 已服用。返回这条记录的本地 id。 */
    suspend fun confirm(
        plan: LocalPlan,
        /** 本次服药是否经过拍照核对。老客户端不传就是没核对过——诚实记录，不猜。 */
        verified: Boolean = false,
        now: LocalDateTime = LocalDateTime.now(),
    ): Long {
        val localId = upsert(
            plan = plan,
            status = DoseStatus.COMPLETED,
            op = RecordOp.CONFIRM,
            delayMinutes = null,
            verified = verified,
            now = now,
            snoozeUntil = null,
        )
        onRecordsChanged()
        return localId
    }

    /**
     * 稍后提醒。
     *
     * 状态保持 `PENDING`（"稍后提醒"不是"延迟完成"），
     * 但 [RecordOp.SNOOZE] 记着当初要点哪个接口——补传时才不会推错。
     *
     * @param snoozeUntil **推到哪一刻**（epoch millis，**绝对时刻**，本机时钟算的）。
     *   必须落盘：首页要知道「下一次服药」是 08:10 而不是 08:00，
     *   手机重启后也要靠它把那次稍后提醒重建出来——
     *   只存相对量「推迟 10 分钟」是重建不出来的。
     */
    suspend fun snooze(
        plan: LocalPlan,
        delayMinutes: Int,
        snoozeUntil: Long,
        now: LocalDateTime = LocalDateTime.now(),
    ): Long {
        val localId = upsert(
            plan = plan,
            status = DoseStatus.PENDING,
            op = RecordOp.SNOOZE,
            delayMinutes = delayMinutes,
            // 还没确认服用，谈不上核对过。
            verified = false,
            now = now,
            snoozeUntil = snoozeUntil,
        )
        onRecordsChanged()
        return localId
    }

    private suspend fun upsert(
        plan: LocalPlan,
        status: DoseStatus,
        op: RecordOp,
        delayMinutes: Int?,
        verified: Boolean,
        now: LocalDateTime,
        snoozeUntil: Long?,
    ): Long {
        var recordId = 0L
        local.mutate { db ->
            val record = buildRecordEntity(
                plan = plan,
                status = status,
                op = op,
                delayMinutes = delayMinutes,
                verified = verified,
                now = now,
                snoozeUntil = snoozeUntil,
            )
            val updated = LocalDbOps.upsertRecord(db, record)
            recordId = updated.records.first { it.planLocalId == plan.localId && it.date == record.date }
                .localId
            updated
        }
        return recordId
    }
}

/**
 * 造一条服药记录（**纯函数**，抽出来是为了能在 JVM 单测里验）。
 *
 * 这一层决定「推延时刻跟不跟着这条记录走」——
 * 少了它，首页就不知道下一次服药是 08:10 还是 08:00，
 * 手机重启后那次稍后提醒也重建不出来。
 *
 * ## [op] 与其它字段的绑定关系
 *
 * - `op = CONFIRM`：**已服用**。`confirmTime` 写上确认时刻；
 *   `delayMinutes` 与 `snoozeUntil` 都是 null（吃完了就没有「推迟」这回事了）。
 * - `op = SNOOZE`：**稍后提醒**。状态仍是 `PENDING`（"稍后提醒"不是"延迟完成"）；
 *   `delayMinutes` 与 `snoozeUntil` 都有值；`confirmTime` 为 null
 *   （还没确认服用，谈不上核对过）。
 */
internal fun buildRecordEntity(
    plan: LocalPlan,
    status: DoseStatus,
    op: RecordOp,
    delayMinutes: Int?,
    verified: Boolean,
    now: LocalDateTime,
    /** 稍后提醒推到哪一刻（epoch millis）；只有 [RecordOp.SNOOZE] 有值。 */
    snoozeUntil: Long?,
): LocalRecordEntity = LocalRecordEntity(
    localId = 0L, // upsert 里会分配
    planLocalId = plan.localId,
    remotePlanId = plan.remoteId,
    titleSnapshot = plan.title,
    date = now.toLocalDate().toString(),
    // 记录里的时刻是**原定**时刻：推延时刻另存在 snoozeUntil 里。
    time = plan.time,
    status = status,
    syncState = RecordSyncState.PENDING_UPLOAD,
    op = op,
    delayMinutes = delayMinutes,
    snoozeUntil = snoozeUntil,
    verified = verified,
    confirmTime = if (op == RecordOp.CONFIRM) {
        now.format(CONFIRM_TIME_FORMAT)
    } else {
        null
    },
)

/** 后端 `confirm_time` 的格式：`yyyy-MM-dd HH:mm:ss`。 */
private val CONFIRM_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private fun LocalMedicine.toEntity(): LocalMedicineEntity =
    LocalMedicineEntity(
        name = name,
        count = count,
        note = note,
        appearance = appearance,
        // 参考照片的相对路径必须带上去：漏了的话参考照片永远丢。
        photoPath = photoPath,
    )
