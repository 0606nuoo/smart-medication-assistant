package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 「这一顿现在到底是几点」。
 *
 * 老人点了「10 分钟后提醒」之后，这一顿的真实时刻就变了（08:00 → 08:10）。
 * 首页的卡片、列表行、时间闸门、漏服判定**全都得用同一个时刻**，
 * 否则界面说 08:00、闹钟 08:10 响、状态在 09:00 就报「待确认」——
 * 三句话互相打架，老人不知道该信哪个。
 *
 * 所以这个判定只能是**一个纯函数**：所有消费方都来问它，别各自算一遍。
 *
 * ## 「推延」是怎么认出来的
 *
 * 推延时刻**只存在本机**（本地记录里的 `snoozeUntil`），后端镜像里没有它——
 * 后端那个 `next_reminder_time` 是服务端本地时间的裸字符串，按本机时区解释会差一个时区。
 *
 * 认一条推延要同时满足：
 *
 * - 是**这条计划**的记录；
 * - 状态还是「待完成」（吃完了就没有「推迟」这回事了）；
 * - 推延时刻**落在这一顿归属的那一天**；
 * - 推延时刻**不早于**计划时刻（推延只会往后推；时钟被拨过可能造出反过来的数据）。
 *
 * ⚠️ **跨零点的推延不挂到当天的这一顿上**：
 * 23:50 那一顿推到**次日** 00:05，那一顿的归属日仍是 23:50 那天。
 * 硬挂上去会让「今天 23:50 那一顿」显示成 00:05——一个已经过去的时间。
 */
data class DoseTiming(
    /** 计划时刻（`HH:mm`）。老数据可能没补零，非法时是空串。 */
    val scheduledTime: String,
    /** 生效时刻（`HH:mm`）：没推延时等于 [scheduledTime]。 */
    val effectiveTime: String,
    /** 生效时刻（日期 + 时刻）；计划时刻非法时为 null。 */
    val effectiveAt: LocalDateTime?,
    /** 这一顿是不是被推迟过。 */
    val delayed: Boolean,
) {
    companion object {

        /**
         * 算「这一顿在 [date] 那天的有效时刻」。
         *
         * @param date 这一顿**归属的那一天**（列表算出来的那天），不是「点击时的那天」。
         */
        fun of(
            plan: LocalPlan,
            records: List<LocalDoseRecord>,
            date: LocalDate,
        ): DoseTiming = of(plan, DoseRecordIndex(records), date)

        /**
         * 索引版的 [of]（判定规则一字不差）。
         *
         * 索引只是把「找这条计划的记录」从「扫一遍全部记录」换成「查一次表」。
         */
        fun of(
            plan: LocalPlan,
            index: DoseRecordIndex,
            date: LocalDate,
        ): DoseTiming {
            // 计划时刻非法 → 排不了闹钟，也无从判断推延是不是往后推的 → 一律按原样。
            val scheduledAt = TimeFormat.normalize(plan.time)
                ?.let { LocalDateTime.of(date, LocalTime.parse(it)) }
                ?: return notDelayed(plan, effectiveAt = null)

            val delayedAt = latestSnoozeTarget(plan, index, date, scheduledAt)
                ?: return notDelayed(plan, effectiveAt = scheduledAt)

            return DoseTiming(
                scheduledTime = plan.time,
                effectiveTime = "%02d:%02d".format(delayedAt.hour, delayedAt.minute),
                effectiveAt = delayedAt,
                delayed = true,
            )
        }

        /** 没推延：生效时刻就是原定时刻（计划时刻非法时没有生效时刻）。 */
        private fun notDelayed(plan: LocalPlan, effectiveAt: LocalDateTime?): DoseTiming =
            DoseTiming(
                scheduledTime = plan.time,
                effectiveTime = plan.time,
                effectiveAt = effectiveAt,
                delayed = false,
            )

        /**
         * 这一顿**最新**的推延时刻；没有符合条件的推延就返回 null。
         *
         * 二次推延取最新的那个：08:10 又推到 08:20，这一顿就是 08:20。
         */
        private fun latestSnoozeTarget(
            plan: LocalPlan,
            index: DoseRecordIndex,
            date: LocalDate,
            scheduledAt: LocalDateTime,
        ): LocalDateTime? = index.allRecordsOf(plan)
            .asSequence()
            .filter { it.status == DoseStatus.PENDING }
            .mapNotNull { it.snoozeUntil }
            .map { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime() }
            .filter { it.toLocalDate() == date && !it.isBefore(scheduledAt) }
            .maxOrNull()
    }
}
