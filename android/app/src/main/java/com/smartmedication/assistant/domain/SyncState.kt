package com.smartmedication.assistant.domain

import kotlinx.serialization.Serializable

/**
 * 一条服药计划**相对后端**的同步状态。
 *
 * 本地优先的核心：本地行自己记着"我还没推给后端 / 我推过了"。
 * 状态持久化在本地库里，所以**重启不丢**——断网时改的计划不会因为进程被杀而消失。
 */
@Serializable
enum class PlanSyncState {

    /** 与后端一致。 */
    SYNCED,

    /** 本地新建，还没 `POST /plans`（此时 `remoteId` 为 null）。 */
    PENDING_CREATE,

    /** 内容改过，还没 `PUT /plans/{remoteId}`。 */
    PENDING_UPDATE,

    /**
     * 墓碑：本地已删，还没 `DELETE /plans/{remoteId}`。
     *
     * **墓碑必须保留 remoteId**——否则同步时不知道该删后端的哪一条。
     * 后端从来没见过的计划（remoteId 为 null）则直接消失，不留墓碑。
     */
    PENDING_DELETE,
}

/** 一条服药记录**相对后端**的同步状态。 */
@Serializable
enum class RecordSyncState {

    /** 还没推给后端。 */
    PENDING_UPLOAD,

    /** 后端已经有了（或远端导入进来的）。 */
    SYNCED,
}

/**
 * 一条服药记录要往后端**做什么**。
 *
 * 后端确认与稍后提醒是**两个不同的接口**（`/records/confirm` 与 `/records/snooze`），
 * 所以本地必须记住当初是哪一种——补传时才知道该调哪个。
 */
@Serializable
enum class RecordOp {

    /** 用户点了「已服用」。 */
    CONFIRM,

    /** 用户点了「N 分钟后提醒」。 */
    SNOOZE,
}
