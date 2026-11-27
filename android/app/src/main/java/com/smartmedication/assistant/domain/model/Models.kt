package com.smartmedication.assistant.domain.model

import com.smartmedication.assistant.domain.DoseStatus

/**
 * 领域模型：**远端契约**的形状。
 *
 * 本地优先之后，界面用的是 `LocalModels.kt` 里的那一套（带本地 id）。
 * 这里留的是同步层用得上的那几个：远端计划详情、远端记录、确认结果。
 *
 * 与 `data/remote` 里的 DTO 分开，是为了让**契约的坑**只在一个地方被消化：
 * 状态字符串在映射层就变成 [DoseStatus]，界面再也拿不到裸字符串。
 */

/** 计划里的一味药（远端形态，带后端的 medicine_id）。 */
data class Medicine(
    val id: Int,
    val name: String,
    val count: Int,
    val note: String?,
    /**
     * 外观描述（可选）。
     *
     * `/plans/today` 的 `next_plan.medicines` **不带**这个字段，
     * 只有 `GET /plans/{id}` 带 → 可空、带默认值。
     */
    val appearance: String? = null,
)

/** `GET /plans/{id}` 的完整信息，含药物明细（这里**有** note）。 */
data class PlanDetail(
    val id: Int,
    val title: String,
    val time: String,
    val medicines: List<Medicine>,
)

/** 远端的一条服药记录。 */
data class DoseRecord(
    /** `HH:mm` */
    val time: String,
    /** 计划名称快照；null = 计划已删且快照取不回来。 */
    val title: String?,
    val status: DoseStatus,
    /** 本次服药是否经过拍照核对。老记录（老后端）没有这个字段 → false。 */
    val verified: Boolean = false,
)

/** 远端的一组记录（按日期）。 */
data class RecordsGroup(
    /** `yyyy-MM-dd` */
    val date: String,
    val records: List<DoseRecord>,
)

/** `POST /records/confirm` 的结果。 */
data class ConfirmResult(
    val planId: Int,
    val status: DoseStatus,
    /** 重复确认时是**原来的**确认时间，客户端不得覆盖。 */
    val confirmTime: String?,
)
