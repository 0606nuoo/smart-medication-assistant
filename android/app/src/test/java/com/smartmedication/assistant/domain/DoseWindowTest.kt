package com.smartmedication.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 首页点计划行的时间闸门。
 *
 * 表格驱动的判定表：每一行是「计划时刻 + 归属日期 + 点击时刻 → 判定」。
 */
class DoseWindowTest {

    private val today = LocalDate.of(2026, 12, 1)

    private fun state(
        planTime: String,
        now: String,
        date: LocalDate = today,
        alreadyReminded: Boolean = false,
    ) = DoseWindow.stateOf(planTime, date, LocalDateTime.parse(now), alreadyReminded)

    // ---------- 窗口内 ----------

    @Test
    fun `正好到点可以进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T08:00"),
        )
    }

    @Test
    fun `提前十分钟整可以进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T07:50"),
        )
    }

    @Test
    fun `提前十一分钟还没到`() {
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state("08:00", "2026-12-01T07:49"),
        )
    }

    @Test
    fun `提前半小时还没到`() {
        // 窗口只有提前 10 分钟：07:30 点进去是「还没到 08:00 的服药时间」。
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state("08:00", "2026-12-01T07:30"),
        )
    }

    @Test
    fun `晚了五十九分还能进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T08:59"),
        )
    }

    // ---------- 过了窗口：到点之后一直进得去 ----------

    @Test
    fun `晚一小时整还能进`() {
        // ⚠️ **不能挡**。
        // 「待确认」（过了 +60 分仍没确认）的唯一解药就是打开提醒页，
        // 闸门若在 +60 分整把它挡在门外 → 状态说「待确认」、入口说「不许进」，
        // 两个语义打架，而且是个死胡同。
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T09:00"),
        )
    }

    @Test
    fun `晚了一小时零一分还能进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T09:01"),
        )
    }

    @Test
    fun `到点后一小时内一定能进`() {
        // **「到点后一小时内一定能进提醒页」这条保证的钉子。**
        listOf(
            "2026-12-01T08:00",
            "2026-12-01T08:30",
            "2026-12-01T08:59",
            "2026-12-01T09:00",
            "2026-12-01T09:30",
        ).forEach { now ->
            assertEquals(
                "到点后却进不去：$now",
                DoseWindowState.WITHIN,
                state("08:00", now),
            )
        }
    }

    @Test
    fun `晚了很久也能进`() {
        // 「晚了」从不构成拒绝服务的理由——老人忘了、饭后才吃都很常见。
        // 挡住 = 替老人断言「这一顿不用吃了」，那是一句假事实。
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T20:00"),
        )
    }

    // ---------- 已经响过提醒：无视时刻一律放行 ----------

    @Test
    fun `这一顿今天已经响过提醒 无论几点都进得去`() {
        // ⚠️ **这条是「刚发了通知却点不进去」那条路的兜底**。
        // 闸门要同时看「列表算出来那天」与「点击那一刻的实时时钟」，
        // 两个时钟只要不一致（系统时间变了、列表是旧的），就会判错。
        // 而「这一顿今天已经响过」是**与时钟无关**的事实：
        // 通知都发了，这一行就一定进得去。
        assertEquals(
            DoseWindowState.WITHIN,
            state(
                planTime = "08:00",
                now = "2026-12-01T07:00",
                alreadyReminded = true,
            ),
        )
    }

    @Test
    fun `已经响过提醒时 列表日期过期仍然作废`() {
        // ⚠️ **「响过了」不能盖过「这一行属于过去的日子」**。
        //
        // 列表停在昨天 + 这一顿昨天响过 → 放行的话，提醒页会按**当前**日期
        // （今天）写服药记录、并把**今天**这一顿标记成已处理 →
        // **今天的药被静默跳过**（记录还记错了日期）。
        //
        // 所以过期判定排在 `alreadyReminded` **前面**：宁可拒绝，不能记错。
        // 列表每 30 秒自己重算一次（周期 tick），过期的行很快就会换掉。
        assertEquals(
            DoseWindowState.EXPIRED,
            state(
                planTime = "08:00",
                now = "2026-12-02T00:20",
                date = LocalDate.of(2026, 12, 1),
                alreadyReminded = true,
            ),
        )
    }

    // ---------- 非法时间：放行 ----------

    @Test
    fun `空时间放行`() {
        // 挡着老人只会给出一句没有主语的话（「还没到  的服药时间」）。
        assertEquals(
            DoseWindowState.WITHIN,
            state("", "2026-12-01T07:00"),
        )
    }

    @Test
    fun `乱写的时间放行`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("abc", "2026-12-01T07:00"),
        )
    }

    @Test
    fun `小时越界的时间放行`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("25:00", "2026-12-01T07:00"),
        )
    }

    // ---------- 老数据没补零 ----------

    @Test
    fun `老数据的不带零时间按补零后算`() {
        // "9:00" 是 09:00，不是 9:00——补零规则见 TimeFormat。
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state("9:00", "2026-12-01T08:00"),
        )
        assertEquals(
            DoseWindowState.WITHIN,
            state("9:00", "2026-12-01T08:50"),
        )
    }

    // ---------- 跨零点 ----------

    @Test
    fun `跨零点 计划在今晚 现在是明天凌晨 判还没到`() {
        // 列表是**明天**算的：这一行是明天 23:50 那一顿，离现在还有 23.5 小时。
        // 绝不能因为「23:50 和 00:20 差 30 分钟」就放行——
        // 那是把还没到点的一顿放进去。
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state(
                planTime = "23:50",
                now = "2026-12-02T00:20",
                date = LocalDate.of(2026, 12, 2),
            ),
        )
    }

    @Test
    fun `跨零点 列表还是昨天时 那一行作废`() {
        // 前台跨零点没重算：列表还是昨天，这一行是昨天 23:50，
        // 现在 00:20 是晚了 30 分钟。
        // ⚠️ 但**日期已经过去了** —— 提醒页会按今天写记录，
        // 昨天那顿就被记到今天。所以判「过期」，不判「可进」。
        assertEquals(
            DoseWindowState.EXPIRED,
            state(
                planTime = "23:50",
                now = "2026-12-02T00:20",
                date = LocalDate.of(2026, 12, 1),
            ),
        )
    }

    @Test
    fun `跨零点 计划在今天凌晨 现在也凌晨 可以进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("00:30", "2026-12-01T00:20"),
        )
    }

    @Test
    fun `跨零点 计划在今天凌晨 现在还没到 判太早`() {
        // 计划 01:00，提前 30 分钟 → 00:30 才开窗。现在 00:20，还没到。
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state("01:00", "2026-12-01T00:20"),
        )
    }

    @Test
    fun `列表日期在未来时 放行`() {
        // 列表日期比今天还晚 → **时钟被拨过 / 列表算错了**，这份列表不可信。
        //
        // ⚠️ 这一条是「刚发了通知却点不进去」那条链的关键一环：
        // 列表是用旧时钟算出来的（那天更晚），闸门却拿新时钟比 →
        // 时刻对不上 → 一句「还没到 12:46 的服药时间」，
        // 而这一行的通知**刚刚才发过**。
        //
        // 放行而不是作废：作废（EXPIRED）只留给「列表停在**过去**」——
        // 那时点进去会把昨天那顿记到今天，是记错日期。
        // 列表来自**未来**时点进去，记录按**当前**（用户以为的）今天写，是对的。
        assertEquals(
            DoseWindowState.WITHIN,
            state(
                planTime = "08:00",
                now = "2026-12-01T07:00",
                date = LocalDate.of(2026, 12, 2),
            ),
        )
    }

    // ---------- 常量关系 ----------

    @Test
    fun `漏服宽限期仍是六十分钟`() {
        // 闸门不再有晚侧，但**漏服宽限期**还是 60 分钟
        // （「待确认」的判定时刻，界面上的状态标签靠它）。
        assertEquals(60, TodayPlanner.MISSED_DOSE_GRACE_MINUTES)
    }

    @Test
    fun `提前十分钟`() {
        // 窗口只有提前 10 分钟：提前半小时就点进去，老人看到的是
        // 「还没到 08:00 的服药时间」——一句挡路的话。
        assertEquals(10, DoseWindow.EARLY_MINUTES)
    }
}
