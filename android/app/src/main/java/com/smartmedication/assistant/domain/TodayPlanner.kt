package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID
import java.time.LocalDateTime

/**
 * 今天要吃哪些药、下一顿是哪一顿——**客户端自己算**。
 *
 * 本地优先之后首页不再用 `GET /plans/today`，所以这里的规则必须与后端
 * `backend/main.py::get_today_plans` **逐条对齐**：
 *
 * ```
 * unfinished = 今天的记录不是 completed/delayed 的计划
 * next       = unfinished 里第一个 time >= current_time 的
 *              （一个都没有就回选 unfinished[0]）
 * ```
 *
 * 两个容易踩的点：
 *
 * - **补零**。后端按**字符串**比较挑下一顿（`row["time"] >= current_time`），
 *   客户端的 `current_time` 也补成两位，两边同形，字符串比较才等价于时间比较。
 *   计划时间在写入本地库时就补过零（`LocalDbOps.normalizeTime`）。
 * - **当前这一分钟仍算"今天"**。08:00:30 时，08:00 那一顿还是"下一顿"。
 */
object TodayPlanner {

    /** `yyyy-MM-dd`。 */
    fun today(now: LocalDateTime): String = now.toLocalDate().toString()

    /**
     * 某个计划今天的状态。
     *
     * 今天有记录 → 记录的状态（已完成 / 延迟完成）；没有 → `PENDING`。
     *
     * 两条兜底：
     * - **取当天的最后一条**（后端也是"后写入的覆盖先写入的"）；
     * - **按名称快照兜底**：`/records` 不带 `plan_id`，别的设备上传的记录
     *   挂不上本地计划，只能按计划名认。认错了顶多状态显示得保守一点，
     *   但认不出来的话，**已经吃过的药会被算进"下一顿"**——老人会再吃一次。
     */
    fun statusOf(
        plan: LocalPlan,
        records: List<LocalDoseRecord>,
        today: String,
    ): DoseStatus {
        val byId = records.filter { it.planLocalId == plan.localId && it.date == today }
        if (byId.isNotEmpty()) return byId.last().status

        if (plan.title.isNotBlank()) {
            val byTitle = records.filter {
                it.date == today &&
                    it.planLocalId == UNKNOWN_PLAN_LOCAL_ID &&
                    it.titleSnapshot == plan.title
            }
            if (byTitle.isNotEmpty()) return byTitle.last().status
        }
        return DoseStatus.PENDING
    }

    /**
     * 今天的服药计划列表（一个计划一行）。
     *
     * 顺序与后端一致：按 `(时间, 计划 id)` 排。
     */
    fun todayEntries(
        plans: List<LocalPlan>,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): List<LocalTodayEntry> {
        val today = today(now)
        return plans
            .sortedWith(compareBy({ it.time }, { it.localId }))
            .map { plan ->
                LocalTodayEntry(
                    planLocalId = plan.localId,
                    title = plan.title,
                    time = plan.time,
                    status = statusOf(plan, records, today),
                )
            }
    }

    /**
     * 下一顿是哪个计划？
     *
     * - 已完成 / 延迟完成的**不算**（今天已经吃过了）；
     * - 取第一个 `time >= 当前时刻` 的；
     * - 一个都没有（今天全吃过了，或剩下的都过了时间）就**回选最早的未完成计划**——
     *   与后端一致：漏吃药的时候，界面要显示"该吃的那顿"，而不是显示"今天没有"。
     */
    fun nextDose(
        plans: List<LocalPlan>,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): LocalPlan? {
        val today = today(now)
        val currentTime = "%02d:%02d".format(now.hour, now.minute)

        val unfinished = plans
            .filter { !statusOf(it, records, today).isCompleted }
            .sortedWith(compareBy({ it.time }, { it.localId }))

        return unfinished.firstOrNull { it.time >= currentTime }
            ?: unfinished.firstOrNull()
    }
}
