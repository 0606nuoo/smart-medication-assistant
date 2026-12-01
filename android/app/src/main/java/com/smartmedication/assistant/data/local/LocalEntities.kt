package com.smartmedication.assistant.data.local

import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import kotlinx.serialization.Serializable

/**
 * 本地库的持久化形态。
 *
 * **整份库用单个 key 存**（见 `LocalStore`）：一次 `edit{}` = 一次原子文件替换，
 * 对账时"计划与记录一起变"能一次落库，不会出现半截状态。
 */
@Serializable
data class LocalDb(
    val schemaVersion: Int = SCHEMA_VERSION,
    val plans: List<LocalPlanEntity> = emptyList(),
    val records: List<LocalRecordEntity> = emptyList(),
    /** 下一个可分配的本 id。 */
    val nextLocalId: Long = 1L,
    /**
     * 增量拉取服药记录的**游标**（已经拉到的最大 `record_id`）。
     *
     * 用途：每轮同步只拉「比它新」的记录，而不是把全部历史重新拉一遍
     * （记录表只增不减，全量拉会越来越慢、越来越费流量）。
     *
     * ⚠️ **0 = 还没拉过** → 下一轮全量拉（老后端没有 `record_id` 时也一直全量）。
     * ⚠️ 本地库被清空（坏 JSON）时游标也归零 → 自动重新全量拉一遍，
     * 这是镜像的天然自愈能力。
     *
     * 纯增量字段：老库 JSON 没有这个 key，解码出来就是 0 ——
     * **不需要迁移**，所以本地的 `schemaVersion` 保持 1 不变。
     */
    val recordsCursor: Long = 0L,
) {
    companion object {
        /** 当前本地库结构版本。结构变了就 +1，读旧版本时按需迁移。 */
        const val SCHEMA_VERSION = 1
    }
}

/**
 * 本地的一条服药计划。
 *
 * [localId] 是本机主键；[remoteId] 是后端的 `plan_id`，null = 还没推上去。
 */
@Serializable
data class LocalPlanEntity(
    val localId: Long,
    val remoteId: Int? = null,
    val title: String,
    /** 已规范化的 `HH:mm`（补零过，`TimeFormat.normalize` 的结果）。 */
    val time: String,
    val medicines: List<LocalMedicineEntity> = emptyList(),
    val syncState: PlanSyncState = PlanSyncState.PENDING_CREATE,
    /** 本地最后修改时间（epoch millis）。 */
    val updatedAt: Long = 0L,
    /**
     * 重复规则：这条计划**不是每天都吃**。
     *
     * 纯增量字段：老库的 JSON 没有这个 key，解码出来就是「每天」——
     * **不需要迁移**，所以本地的 `schemaVersion` 保持 1 不变。
     */
    val repeat: RepeatRule = RepeatRule(),
    /**
     * **远端**这条计划的版本号（客户端最后一次看到它时的版本）。
     *
     * 用途：判断「远端是不是比我上次看到的更新」——
     * 是的话，本机只是**落后**（没改过），应该**导入远端镜像**，
     * 而不是拿本机那份去覆盖远端（那是多设备「乒乓」的根源）。
     *
     * ⚠️ **0 = 不知道**（老库、还没同步过、老后端没有版本号）：
     * 不知道的时候**不做版本判断**，行为与今天完全一样。
     *
     * 纯增量字段：老库 JSON 没有这个 key，解码出来就是 0 ——
     * **不需要迁移**，所以本地的 `schemaVersion` 保持 1 不变。
     */
    val remoteVersion: Int = 0,
)

@Serializable
data class LocalMedicineEntity(
    val name: String,
    val count: Int,
    val note: String? = null,
    /**
     * 外观描述（可选）：AI 识别时自动回填的颜色、形状、刻字等描述。
     *
     * ⚠️ **它不参与身份认定，也不再展示给用户**：
     * 身份认定靠**图对图** + **照片上的药名**。
     * 字段留着是因为**后端 `medicines.appearance` 是真实列**，
     * 同步对账要比它 —— 删了会让本地与远端镜像漂移。
     *
     * 纯增量字段：旧 JSON 缺这个 key 时解码成 null，**不需要迁移**，
     * 所以本地的 `schemaVersion` 保持 1 不变。
     */
    val appearance: String? = null,
    /**
     * 参考照片：设备本地的相对路径（filesDir/medicine_photos/xxx.jpg）。
     * null = 这味药没有参考照片。
     *
     * ⚠️ **设备本地字段，不进远端镜像**——后端不知道参考照片长什么样。
     * 所以同步比对时必须忽略它（见 `syncComparable`），否则本地有值、远端恒为 null
     * → 每轮都判成「远端漂移」→ 每 60 秒推一次 PUT，永远推不完。
     */
    val photoPath: String? = null,
)

/**
 * 本地的一条服药记录。
 *
 * **一天一个计划一条**：snooze 之后再 confirm 会**改写同一条**（`op` 从 SNOOZE
 * 变成 CONFIRM、状态变成 COMPLETED），而不是新加一条——否则界面上会出现
 * "08:00 待完成"和"08:00 已完成"两行，老人会以为要吃两次。
 */
@Serializable
data class LocalRecordEntity(
    val localId: Long,
    /** 引用本地计划。计划被删后这个 id 可能查无此plan，靠 [titleSnapshot] 显示。 */
    val planLocalId: Long,
    /** 上传时用的后端 `plan_id`；计划还没同步时为 null → 上传必须等。 */
    val remotePlanId: Int? = null,
    /** 计划名称快照（对应后端 `records.plan_title`）。 */
    val titleSnapshot: String? = null,
    /** `yyyy-MM-dd`。 */
    val date: String,
    /** `HH:mm`（计划的时刻）。 */
    val time: String,
    val status: DoseStatus = DoseStatus.PENDING,
    val syncState: RecordSyncState = RecordSyncState.PENDING_UPLOAD,
    /** 推给后端时执行的动作。 */
    val op: RecordOp = RecordOp.CONFIRM,
    /** snooze 的延迟分钟数（[op] 为 SNOOZE 时有效）。 */
    val delayMinutes: Int? = null,
    /**
     * snooze **推到哪一刻**（epoch millis，本机时钟）。
     *
     * ⚠️ **只在本机，不进远端镜像**：后端有 `next_reminder_time`，
     * 但那是服务端本地时间的裸字符串，按本机时区解释会差一个时区；
     * 而且这一顿到底推到几点，是**这台设备上发生的事**，不是远端该知道的事实。
     *
     * 有了它，首页才知道「下一次服药」是 08:10 而不是 08:00，
     * 重启手机后也才能把那次稍后提醒**重建**出来
     * （系统闹钟表在重启后是空的，只存相对量「推迟 10 分钟」是重建不出来的）。
     */
    val snoozeUntil: Long? = null,
    /** 确认时间 `yyyy-MM-dd HH:mm:ss`（用户点了「已服用」的时刻）。 */
    val confirmTime: String? = null,
    /**
     * 本次服药是否经过拍照核对。false = 走了例外入口（或老数据）。
     *
     * 纯增量字段：老记录解出来是 false——**诚实的默认**
     * （老版本根本没有核对这回事）。
     */
    val verified: Boolean = false,
)
