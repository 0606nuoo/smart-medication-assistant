package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalDb
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity

/**
 * 同步结果的**增量**写回。
 *
 * 一轮同步要拉 N 次网络请求（`GET /plans` + 每个计划一次 `GET /plans/{id}`），
 * 这期间用户可能又改了计划、又点了「已服用」。
 * **整表覆盖会把用户这几秒的操作抹掉**：
 *
 * - 新建的计划凭空消失（而且紧接着重排闹钟，连它的闹钟也一起没了）；
 * - 刚点的「已服用」跳回「待完成」，那条记录再也不会上传；
 * - `nextLocalId` 一起被回退，下一条计划复用旧 id，历史记录会指向别的计划。
 *
 * 所以写回只动两类行：
 *
 * 1. 这一轮算过、而且**用户没再改过**的行 → 用对账结果；
 * 2. 同步期间被用户改过的行 → **原样保留**（用户比同步权威）。
 *
 * 纯函数，好让单测直接盯住这几条。
 */
object LocalMerge {

    /** 合并计划。 */
    fun mergePlans(
        current: LocalDb,
        snapshot: List<LocalPlanEntity>,
        computed: List<LocalPlanEntity>,
        nextLocalId: Long = 0L,
    ): LocalDb {
        val snapshotById = snapshot.associateBy { it.localId }
        val computedById = computed.associateBy { it.localId }
        val currentIds = current.plans.map { it.localId }.toSet()
        val snapshotIds = snapshotById.keys

        val merged = current.plans.map { cur ->
            val snap = snapshotById[cur.localId]
            val comp = computedById[cur.localId]
            when {
                // 同步期间被改过 → 以用户为准
                snap != null && cur != snap -> cur
                comp != null -> comp
                else -> cur
            }
        }
        // 只有"这一轮新出现"的行才是导入的；快照里有、现在没了的是用户删掉的，
        // **不能加回来**。
        val added = computed.filter { it.localId !in snapshotIds && it.localId !in currentIds }

        return current.copy(
            plans = merged + added,
            nextLocalId = maxOf(current.nextLocalId, nextLocalId),
        )
    }

    /** 合并记录：道理与计划一样——别把同步期间新点的「已服用」抹掉。 */
    fun mergeRecords(
        current: LocalDb,
        snapshot: List<LocalRecordEntity>,
        computed: List<LocalRecordEntity>,
        nextLocalId: Long = 0L,
    ): LocalDb {
        val snapshotById = snapshot.associateBy { it.localId }
        val computedById = computed.associateBy { it.localId }
        val currentIds = current.records.map { it.localId }.toSet()
        val snapshotIds = snapshotById.keys

        val merged = current.records.map { cur ->
            val snap = snapshotById[cur.localId]
            val comp = computedById[cur.localId]
            when {
                snap != null && cur != snap -> cur
                comp != null -> comp
                else -> cur
            }
        }
        val added = computed.filter { it.localId !in snapshotIds && it.localId !in currentIds }

        return current.copy(
            records = merged + added,
            nextLocalId = maxOf(current.nextLocalId, nextLocalId),
        )
    }
}
