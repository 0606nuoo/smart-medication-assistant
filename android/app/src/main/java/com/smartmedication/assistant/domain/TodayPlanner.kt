package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.domain.model.UNKNOWN_PLAN_LOCAL_ID
import java.time.LocalDateTime
import java.time.LocalTime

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
     * @param now 当前时刻。用来判"今天"（日期）与漏服（过了宽限期没有）。
     */
    fun statusOf(
        plan: LocalPlan,
        records: List<LocalDoseRecord>,
        now: LocalDateTime,
    ): DoseStatus {
        val today = today(now)
        val byId = records.filter { it.planLocalId == plan.localId && it.date == today }
        val matched = byId.ifEmpty {
            if (plan.title.isNotBlank()) {
                records.filter {
                    it.date == today &&
                        it.planLocalId == UNKNOWN_PLAN_LOCAL_ID &&
                        it.titleSnapshot == plan.title
                }
            } else {
                emptyList()
            }
        }

        // 今天完成过（已完成 / 延迟完成）→ 这一顿吃过了，不是漏服。
        // 「后写入的覆盖先写入的」：取最后一条的状态。
        if (matched.any { it.status.isCompleted }) return matched.last().status

        // 今天**没有**「已完成」的记录——两种都算"没吃"：
        // 一条记录都没有，或者只有 snooze 留下的待完成记录。
        return if (isMissed(plan, now)) DoseStatus.UNCONFIRMED else DoseStatus.PENDING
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
        return plans
            .sortedWith(compareBy({ it.time }, { it.localId }))
            .map { plan ->
                LocalTodayEntry(
                    planLocalId = plan.localId,
                    title = plan.title,
                    time = plan.time,
                    status = statusOf(plan, records, now),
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
        val currentTime = "%02d:%02d".format(now.hour, now.minute)

        val unfinished = plans
            // 漏服（UNCONFIRMED）**也不算已完成**——漏吃药的时候，
            // 界面要显示"该吃的那顿"，不是"今天没有"。
            .filter { !statusOf(it, records, now).isCompleted }
            .sortedWith(compareBy({ it.time }, { it.localId }))

        return unfinished.firstOrNull { it.time >= currentTime }
            ?: unfinished.firstOrNull()
    }

    /**
     * 这一顿是不是漏服（过了计划时刻 + 宽限期仍没有「已完成」的记录）。
     *
     * **纯客户端显示态**：不落库、不写记录、不上传后端——
     * `unconfirmed` 在后端仍然没有产生路径，只是界面上把"没吃"说出来。
     */
    private fun isMissed(plan: LocalPlan, now: LocalDateTime): Boolean {
        // 非法时间（老数据里可能有 ""）不算漏服——它压根排不了闹钟。
        val normalized = TimeFormat.normalize(plan.time) ?: return false
        // **按「今天」的这一刻算**，不是拿裸 HH:mm 去比。
        // 计划 23:50、现在是**次日** 00:50 时，"23:50" + 60min <= "00:50"
        // 会判成"已过宽限期"→ 误报漏服；而 23:50 那个计划在次日还没到点。
        // 锚定到今天的日期再比，跟后端用字符串比较挑「下一顿」是同一类坑。
        val scheduledAt = LocalDateTime.of(now.toLocalDate(), LocalTime.parse(normalized))
        val graceEndsAt = scheduledAt.plusMinutes(MISSED_DOSE_GRACE_MINUTES.toLong())
        return !now.isBefore(graceEndsAt)
    }
}
