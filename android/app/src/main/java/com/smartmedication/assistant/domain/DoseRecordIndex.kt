package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID

/**
 * 服药记录的**索引**。
 *
 * ## 为什么要有它
 *
 * 首页每 30 秒要重算一次「今天该吃哪些药、下一顿是哪一顿」。
 * 原来每次重算都要**按计划逐条扫全量记录**：
 *
 * - [TodayPlanner.statusOf] 对每条计划 `filter` 一遍全部记录；
 * - [DoseTiming.of] 又对每条计划 `filter` 一遍全部记录；
 * - 而这两个在一轮重算里被调用**好几遍**（挑下一顿一遍、今日列表一遍、
 *   卡片的时刻再来一遍）。
 *
 * 10 条计划 × 1000 条记录 × 好几遍 ≈ 几万次扫描，**而且在主线程上**。
 *
 * 建一次索引，之后每条计划都是 O(1) 查表：总代价 O(记录数 + 计划数)。
 *
 * ## 它不改变任何判定
 *
 * 索引只是把「找记录」从「每次扫一遍」换成「查一次表」——
 * **判定的规则一个字没动**（规则在 [TodayPlanner] 与 [DoseTiming] 的注释里）。
 * `DoseRecordIndexTest` 用**逐条相等**钉住这一点。
 */
class DoseRecordIndex(records: List<LocalDoseRecord>) {

    /**
     * (计划 id, 日期) → 记录。
     *
     * 用来答「这条计划今天有哪些记录」。
     */
    private val byPlanAndDate: Map<Pair<Long, String>, List<LocalDoseRecord>> =
        records.groupBy { it.planLocalId to it.date }

    /**
     * (日期, 名称快照) → 记录。
     *
     * 只收「挂不到具体计划上」的记录（[UNKNOWN_PLAN_LOCAL_ID]）——
     * 那是别的设备上传的记录（`/records` 不带 `plan_id`），
     * 本机只能按**名称快照**反查。
     */
    private val byDateAndTitle: Map<Pair<String, String?>, List<LocalDoseRecord>> =
        records
            .filter { it.planLocalId == UNKNOWN_PLAN_LOCAL_ID }
            .groupBy { it.date to it.titleSnapshot }

    /**
     * 计划 id → 该计划的全部记录。
     *
     * 用来答「这条计划有没有被推迟过、推到几点」。
     */
    private val byPlan: Map<Long, List<LocalDoseRecord>> =
        records.groupBy { it.planLocalId }

    /** 这条计划今天的记录。 */
    fun recordsOf(plan: LocalPlan, date: String): List<LocalDoseRecord> =
        byPlanAndDate[plan.localId to date].orEmpty()

    /**
     * 今天这条计划的记录（找不到时按**名称快照**兜底）。
     *
     * ⚠️ 兜底只查「挂不到计划上」的记录（别的设备上传的）——
     * 本机自己的记录一定挂在计划上，不需要按名字找。
     *
     * 判据与 [TodayPlanner.statusOf] 的列表版**逐条一致**。
     */
    fun recordsOfWithFallback(plan: LocalPlan, date: String): List<LocalDoseRecord> {
        val own = recordsOf(plan, date)
        if (own.isNotEmpty()) return own
        if (plan.title.isBlank()) return emptyList()
        return byDateAndTitle[date to plan.title].orEmpty()
    }

    /** 这条计划的所有记录（判断推延时用）。 */
    fun allRecordsOf(plan: LocalPlan): List<LocalDoseRecord> =
        byPlan[plan.localId].orEmpty()
}
