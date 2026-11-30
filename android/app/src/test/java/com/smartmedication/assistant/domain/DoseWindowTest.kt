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
    ) = DoseWindow.stateOf(planTime, date, LocalDateTime.parse(now))

    // ---------- 窗口内 ----------

    @Test
    fun `正好到点可以进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T08:00"),
        )
    }

    @Test
    fun `提前半小时整可以进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T07:30"),
        )
    }

    @Test
    fun `提前三十一分还没到`() {
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state("08:00", "2026-12-01T07:29"),
        )
    }

    @Test
    fun `晚了五十九分还能进`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state("08:00", "2026-12-01T08:59"),
        )
    }

    // ---------- 过了窗口 ----------

    @Test
    fun `晚一小时整算过了`() {
        // ⚠️ 与 isMissed 判漏服同刻：恰好 +60 分就已经是「待确认」了。
        // 窗口若把这一分还算「可进」，列表上写着「待确认」的行却能点进去。
        assertEquals(
            DoseWindowState.TOO_LATE,
            state("08:00", "2026-12-01T09:00"),
        )
    }

    @Test
    fun `晚了一小时零一分算过了`() {
        assertEquals(
            DoseWindowState.TOO_LATE,
            state("08:00", "2026-12-01T09:01"),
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
            state("9:00", "2026-12-01T08:45"),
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
    fun `跨零点 列表还是昨天时 锚昨天判晚了半小时仍可进`() {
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
    fun `列表停在昨天时那一行作废`() {
        // App 停在前台跨过零点，列表还停在昨天。
        // 点昨天 23:50 那行 —— 提醒页会按**今天**写记录，
        // 昨天那顿就被记到今天，今天 23:50 那顿又被跳过。
        // 所以过期日期的行直接作废（宁可拒绝，不能记错日期）。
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
    fun `列表日期等于今天时不算过期`() {
        assertEquals(
            DoseWindowState.WITHIN,
            state(
                planTime = "08:00",
                now = "2026-12-01T08:00",
                date = LocalDate.of(2026, 12, 1),
            ),
        )
    }

    @Test
    fun `列表日期在未来时不算过期`() {
        // 列表日期比今天还晚（时钟被调过之类）→ 不作废，按时刻判。
        assertEquals(
            DoseWindowState.TOO_EARLY,
            state(
                planTime = "08:00",
                now = "2026-12-01T07:00",
                date = LocalDate.of(2026, 12, 2),
            ),
        )
    }

    // ---------- 常量关系 ----------

    @Test
    fun `晚六十分钟与漏服宽限期同值但各自独立`() {
        // 钉住这个关系：数值必须一致（否则列表写「待确认」的行还能点进去），
        // 但不能是同一个引用（否则两个语义被绑死）。
        assertEquals(60, DoseWindow.LATE_MINUTES)
        assertEquals(60, TodayPlanner.MISSED_DOSE_GRACE_MINUTES)
    }

    @Test
    fun `提前三十分钟`() {
        assertEquals(30, DoseWindow.EARLY_MINUTES)
    }
}
