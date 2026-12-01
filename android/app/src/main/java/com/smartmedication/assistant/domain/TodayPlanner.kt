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
 *
 * 另外还派生一个**纯显示态**：[DoseStatus.UNCONFIRMED]（「待确认」）——
 * 过了计划时刻 + [MISSED_DOSE_GRACE_MINUTES] 分钟还没有「已完成」的记录，
 * 这一顿就是**漏服**。它**不落库、不上传**（见 [isMissed]）。
 *
 * ## 重复规则
 *
 * 不是每天都吃的计划（每周几 / 每 N 天），**今天不是服药日就不该出现在
 * 今天的列表里**，也不该被挑成「下一顿」——否则界面会说「今天不用吃药」
 * 却把下一顿指给一条今天不用吃的计划。
 *
 * 判定只有一个入口：[com.smartmedication.assistant.domain.model.RepeatRule.dosesOn]，
 * 与后端 `backend/main.py::doses_on` 逐条对齐。
 */
object TodayPlanner {

    /**
     * 漏服宽限期（分钟）：过了计划时刻这么多分钟还没确认 → 判为「待确认」。
     *
     * 为什么是 60 分钟：老人偶尔会晚一点才吃（饭后、忘了带药、等家人回来），
     * 刚过点就判"漏吃"会天天误报，报警就没人信了。
     * 一小时之后还没动静，才值得提醒一句"这一顿你还没吃"。
     */
    const val MISSED_DOSE_GRACE_MINUTES = 60

    /** `yyyy-MM-dd`。 */
    fun today(now: LocalDateTime): String = now.toLocalDate().toString()

    /**
     * 某个计划今天的状态。
     *
     * - 今天有「已完成 / 延迟完成」的记录 → 那条记录的状态；
     * - 没有 → `PENDING`；过了宽限期还没完成 → [DoseStatus.UNCONFIRMED]（漏服）。
     *
     * 两条兜底：
     * - **取当天的最后一条**（后端也是"后写入的覆盖先写入的"）；
     * - **按名称快照兜底**：`/records` 不带 `plan_id`，别的设备上传的记录
     *   挂不上本地计划，只能按计划名认。认错了顶多状态显示得保守一点，
     *   但认不出来的话，**已经吃过的药会被算进"下一顿"**——老人会再吃一次。
     *
     * ⚠️ **护栏加在入口**：今天**不是服药日** → 一律不判漏服。
     * `ui/reminder/ReminderViewModel.kt` 直接调本函数，不经过 [todayEntries]
     * 的过滤；只在 [isMissed] 里加护栏的话，老人在提醒页打开一条
     * 「今天不用吃」的计划，界面会显示「待确认」——**替老人断言"今天还没吃药"**。
     *
     * @param now 当前时刻。用来判"今天"（日期）与漏服（过了宽限期没有）。
     */
    fun statusOf(
        plan: LocalPlan,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): DoseStatus = statusOf(plan, DoseRecordIndex(records), now)

    /**
     * 索引版的 [statusOf]。
     *
     * ⚠️ **判定规则与列表版一字不差**——列表版就是「建个索引再委托到这里」，
     * 两条路径走**同一份代码**，不可能漂移。
     */
    fun statusOf(
        plan: LocalPlan,
        index: DoseRecordIndex,
        now: LocalDateTime,
    ): DoseStatus {
        val today = today(now)
        val matched = index.recordsOfWithFallback(plan, today)

        // 今天完成过（已完成 / 延迟完成）→ 这一顿吃过了，不是漏服。
        // 「后写入的覆盖先写入的」：取最后一条的状态。
        if (matched.any { it.status.isCompleted }) return matched.last().status

        // 今天不是服药日 → 不是「还没吃药」，是「今天不用吃药」。
        // 判成「待确认」是替老人断言了一件假事实。
        if (!plan.repeat.dosesOn(now.toLocalDate())) return DoseStatus.PENDING

        // 今天**没有**「已完成」的记录——两种都算"没吃"：
        // 一条记录都没有，或者只有 snooze 留下的待完成记录。
        return if (isMissed(plan, index, now)) DoseStatus.UNCONFIRMED else DoseStatus.PENDING
    }

    /**
     * 今天的服药计划列表（一个计划一行）。
     *
     * **先按重复规则过滤**（今天不是服药日的计划不进列表），再排序。
     * 顺序与后端一致：按 `(时间, 计划 id)` 排。
     *
     * ⚠️ **排序用的是「生效时刻」**，不是原定时刻：
     * 老人点了「10 分钟后提醒」，那一顿就变成 08:10 了——
     * 列表得按 08:10 排，界面上显示的也是 08:10。
     */
    fun todayEntries(
        plans: List<LocalPlan>,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): List<LocalTodayEntry> =
        todayEntries(plans, DoseRecordIndex(records), now)

    /** 索引版的 [todayEntries]（判定规则一字不差）。 */
    fun todayEntries(
        plans: List<LocalPlan>,
        index: DoseRecordIndex,
        now: LocalDateTime,
    ): List<LocalTodayEntry> {
        val date = now.toLocalDate()
        return plans
            // 今天不是服药日的计划不进今天的列表（后端 `/plans/today` 同款过滤）。
            .filter { it.repeat.dosesOn(date) }
            .map { plan -> plan to DoseTiming.of(plan, index, date) }
            .sortedWith(
                compareBy<Pair<LocalPlan, DoseTiming>>(
                    // 时刻非法（老数据里可能有 ""）的排最后：它压根排不了闹钟。
                    { it.second.effectiveAt ?: LocalDateTime.MAX },
                    { it.first.localId },
                )
            )
            .map { (plan, timing) ->
                LocalTodayEntry(
                    planLocalId = plan.localId,
                    title = plan.title,
                    time = plan.time,
                    status = statusOf(plan, index, now),
                    delayedTime = if (timing.delayed) timing.effectiveTime else null,
                )
            }
    }

    /**
     * 下一顿是哪个计划？
     *
     * - **今天不是服药日**的计划不算（它今天不用吃）；
     * - 已完成 / 延迟完成的**不算**（今天已经吃过了）；
     * - 取第一个 `time >= 当前时刻` 的；
     * - 一个都没有（今天全吃过了，或剩下的都过了时间）就**回选最早的未完成计划**——
     *   与后端一致：漏吃药的时候，界面要显示"该吃的那顿"，而不是显示"今天没有"。
     *
     * ⚠️ **比较与排序都用「生效时刻」**：推延到 08:10 的那一顿，
     * 在 08:05 时仍然是「还没到」的那一顿，不能因为原定时刻 08:00 已过就跳过它。
     */
    fun nextDose(
        plans: List<LocalPlan>,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): LocalPlan? = nextDose(plans, DoseRecordIndex(records), now)

    /** 索引版的 [nextDose]（判定规则一字不差）。 */
    fun nextDose(
        plans: List<LocalPlan>,
        index: DoseRecordIndex,
        now: LocalDateTime,
    ): LocalPlan? {
        val currentTime = "%02d:%02d".format(now.hour, now.minute)
        val date = now.toLocalDate()

        val unfinished = plans
            // 今天不是服药日的计划不参与（它今天不用吃）。
            .filter { it.repeat.dosesOn(date) }
            // 漏服（UNCONFIRMED）**也不算已完成**——漏吃药的时候，
            // 界面要显示"该吃的那顿"，不是"今天没有"。
            .filter { !statusOf(it, index, now).isCompleted }
            .map { it to DoseTiming.of(it, index, date) }
            .sortedWith(
                compareBy<Pair<LocalPlan, DoseTiming>>(
                    { it.second.effectiveAt ?: LocalDateTime.MAX },
                    { it.first.localId },
                )
            )

        return unfinished.firstOrNull { (_, timing) ->
            (TimeFormat.normalize(timing.effectiveTime) ?: timing.effectiveTime) >= currentTime
        }?.first
            ?: unfinished.firstOrNull()?.first
    }

    /**
     * 这一顿是不是漏服（过了计划时刻 + 宽限期仍没有「已完成」的记录）。
     *
     * **纯客户端显示态**：不落库、不写记录、不上传后端——
     * `unconfirmed` 在后端仍然没有产生路径，只是界面上把"没吃"说出来。
     *
     * ⚠️ **宽限期从「生效时刻」起算**：这一顿被推到 08:10，
     * 那就该 09:10 之后才说漏服——08:10 的提醒还没响就说漏服是冤枉人。
     */
    private fun isMissed(
        plan: LocalPlan,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): Boolean = isMissed(plan, DoseRecordIndex(records), now)

    /** 索引版的 [isMissed]（判定规则一字不差）。 */
    private fun isMissed(
        plan: LocalPlan,
        index: DoseRecordIndex,
        now: LocalDateTime,
    ): Boolean {
        // 双保险：今天不是服药日就不是「漏服」。
        if (!plan.repeat.dosesOn(now.toLocalDate())) return false
        // 非法时间（老数据里可能有 ""）不算漏服——它压根排不了闹钟。
        val effectiveAt = DoseTiming.of(plan, index, now.toLocalDate()).effectiveAt
            ?: return false
        // **按「今天」的这一刻算**，不是拿裸 HH:mm 去比。
        // 计划 23:50、现在是**次日** 00:50 时，"23:50" + 60min <= "00:50"
        // 会判成"已过宽限期"→ 误报漏服；而 23:50 那个计划在次日还没到点。
        // 锚定到今天的日期再比，跟后端用字符串比较挑「下一顿」是同一类坑。
        val graceEndsAt = effectiveAt.plusMinutes(MISSED_DOSE_GRACE_MINUTES.toLong())
        return !now.isBefore(graceEndsAt)
    }
}
