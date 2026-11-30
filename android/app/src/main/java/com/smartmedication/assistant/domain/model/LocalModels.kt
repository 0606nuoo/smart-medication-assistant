package com.smartmedication.assistant.domain.model

import com.smartmedication.assistant.domain.DoseStatus

/**
 * 本地库里的服药计划（界面用的形态）。
 *
 * [localId] 是**本机**的主键：界面 key、导航参数、闹钟 extras、通知 id 全用它。
 * 后端的 `plan_id` 只在同步层出现（见 `LocalPlanEntity.remoteId`），
 * 界面永远不碰它。
 */
data class LocalPlan(
    val localId: Long,
    val title: String,
    /** `HH:mm`（写入时已补零）。 */
    val time: String,
    val medicines: List<LocalMedicine>,
    /** 远端 id；null = 还没推给后端。 */
    val remoteId: Int? = null,
    /**
     * 重复规则：这条计划**不是每天都吃**。
     *
     * 默认值是「每天」——老库里没有这个字段，解出来就是每天，
     * 语义与加这个字段之前完全一样。
     */
    val repeat: RepeatRule = RepeatRule(),
)

/** 计划里的一味药。 */
data class LocalMedicine(
    val name: String,
    val count: Int,
    val note: String? = null,
    /**
     * 外观描述（可选）：AI 识别时自动回填的颜色、形状、刻字等描述。
     * null = 没填。
     *
     * ⚠️ **它不参与身份认定，也不再展示给用户**：
     * 身份认定靠**图对图** + **照片上的药名**（见 `ai/compare.py`）。
     * 字段留着是因为**后端 `medicines.appearance` 是真实列**，
     * 同步对账要比它 —— 删了会让本地与远端镜像漂移。
     */
    val appearance: String? = null,
    /**
     * 参考照片：设备本地的相对路径（filesDir/medicine_photos/xxx.jpg）。
     * null = 这味药没有参考照片。
     *
     * **设备本地的私事**：只在本机，不进远端镜像。
     */
    val photoPath: String? = null,
)

/**
 * 本地库里的服药记录。
 *
 * [planLocalId] 指向本地计划；[titleSnapshot] 是**名称快照**——
 * 计划被删了也要记得当时叫什么（对应后端 `records.plan_title`）。
 */
data class LocalDoseRecord(
    val localId: Long,
    val planLocalId: Long,
    val titleSnapshot: String?,
    /** `yyyy-MM-dd`。 */
    val date: String,
    /** `HH:mm`（计划的时刻）。 */
    val time: String,
    val status: DoseStatus,
    /** 用户点了「已服用」的时刻（epoch millis）。 */
    val confirmedAt: Long? = null,
    /** 稍后提醒的分钟数。 */
    val delayMinutes: Int? = null,
    /** 本次服药是否经过拍照核对。false = 走了例外入口（或老数据）。 */
    val verified: Boolean = false,
)

/**
 * "不知道属于哪个本地计划"的记录 id。
 *
 * `/records` 不带 `plan_id`，从别的设备导入的记录挂不上本地计划——
 * 先挂到这个哨兵值上，再按**名称快照**兜底（见 `TodayPlanner.statusOf`）。
 */
const val UNKNOWN_PLAN_LOCAL_ID = 0L

/** 首页「今日服药计划」列表里的一行。 */
data class LocalTodayEntry(
    val planLocalId: Long,
    val title: String,
    /** `HH:mm`。 */
    val time: String,
    val status: DoseStatus,
)
