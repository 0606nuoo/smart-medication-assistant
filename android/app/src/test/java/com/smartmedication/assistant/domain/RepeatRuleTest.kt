package com.smartmedication.assistant.domain

import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 重复规则的判定与推算。
 *
 * ⚠️ **这张表与后端 `backend/tests/test_api.py` 里的重复规则用例是同一张表**——
 * 日期与期望逐条对齐（后端那张表的"今天"固定在 2026-10-07，周三，ISO 星期 3）。
 *
 * 两边算得不一样，老人看到的界面就会和通知对不上：界面说"今天不用吃药"，
 * 闹钟却响了；或者界面说"该吃了"，闹钟却没响。
 */
class RepeatRuleTest {

    private val daily = RepeatRule()

    private fun weekly(vararg days: Int) = RepeatRule(
        type = RepeatType.WEEKLY,
        daysOfWeek = days.toSet(),
    )

    private fun interval(days: Int, anchor: String?) = RepeatRule(
        type = RepeatType.INTERVAL,
        intervalDays = days,
        startDate = anchor,
    )

    private fun date(text: String): LocalDate = LocalDate.parse(text)

    // ---------- dosesOn：与后端 doses_on 逐条对齐 ----------

    @Test
    fun `每天都吃`() {
        assertTrue(daily.dosesOn(date("2026-10-05")))
        assertTrue(daily.dosesOn(date("2026-10-07")))
        assertTrue(daily.dosesOn(date("2026-10-09")))
    }

    @Test
    fun `每周一三五 周三该吃`() {
        // 后端：周一三五 → 2026-10-07 是周三，该出现。
        assertTrue(weekly(1, 3, 5).dosesOn(date("2026-10-07")))
    }

    @Test
    fun `只选周一 周三不吃`() {
        assertFalse(weekly(1).dosesOn(date("2026-10-07")))
    }

    @Test
    fun `只选周四 换到周四就该吃`() {
        // 后端：只选周四 → 换到 2026-10-08（周四）就该出现。
        assertTrue(weekly(4).dosesOn(date("2026-10-08")))
        assertFalse(weekly(4).dosesOn(date("2026-10-07")))
    }

    @Test
    fun `星期用的是 ISO 编号 周日是 7 不是 0`() {
        // 2026-10-11 是周日（ISO 7）。用 0 当周日会永远判错。
        assertTrue(weekly(7).dosesOn(date("2026-10-11")))
        assertFalse(weekly(7).dosesOn(date("2026-10-07")))
    }

    @Test
    fun `每 2 天一次 锚点当天就是服药日`() {
        assertTrue(interval(2, "2026-10-05").dosesOn(date("2026-10-05")))
    }

    @Test
    fun `每 2 天一次 相位对得上的日子才吃`() {
        // 后端：每 2 天一次、锚点 2026-10-05 → 10-05 / 10-07 / 10-09 是服药日。
        val rule = interval(2, "2026-10-05")
        assertTrue(rule.dosesOn(date("2026-10-07")))
        assertTrue(rule.dosesOn(date("2026-10-09")))
    }

    @Test
    fun `每 2 天一次 差一天不是服药日`() {
        // 后端：锚点 2026-10-05、每 2 天 → 10-06 / 10-08 不吃。
        val rule = interval(2, "2026-10-05")
        assertFalse(rule.dosesOn(date("2026-10-06")))
        assertFalse(rule.dosesOn(date("2026-10-08")))
    }

    @Test
    fun `锚点之前不是服药日`() {
        assertFalse(interval(2, "2026-10-05").dosesOn(date("2026-10-04")))
    }

    @Test
    fun `还没到开始日就不吃`() {
        // 后端：还没到起始日 → 今天不吃。
        val rule = RepeatRule(startDate = "2026-10-08")
        assertFalse(rule.dosesOn(date("2026-10-07")))
        assertTrue(rule.dosesOn(date("2026-10-08")))
    }

    @Test
    fun `结束日当天还是要吃`() {
        // 后端：end_date 就是今天 → 今天还吃（不是过期）。
        val rule = RepeatRule(startDate = "2026-10-01", endDate = "2026-10-07")
        assertTrue(rule.dosesOn(date("2026-10-07")))
    }

    @Test
    fun `过了结束日就不吃 计划自动过期`() {
        // 后端：end_date 已过 → 计划自动过期。
        val rule = RepeatRule(endDate = "2026-10-06")
        assertFalse(rule.dosesOn(date("2026-10-07")))
    }

    @Test
    fun `间隔没有锚点时兜底为每天都吃`() {
        // 没有锚点就不知道相位——宁可多提醒也不要漏（与后端同一套兜底）。
        val rule = interval(3, null)
        assertTrue(rule.dosesOn(date("2026-10-05")))
        assertTrue(rule.dosesOn(date("2026-10-06")))
        assertTrue(rule.dosesOn(date("2026-10-07")))
    }

    @Test
    fun `间隔小于 1 不抛异常 按 1 处理`() {
        // 取模的除数是 0 会炸成 ArithmeticException——库里撞上坏数据也不能崩。
        val rule = interval(0, "2026-10-05")
        assertTrue(rule.dosesOn(date("2026-10-05")))
        assertTrue(rule.dosesOn(date("2026-10-06")))
        assertTrue(rule.dosesOn(date("2026-10-07")))
    }

    @Test
    fun `非法日期当作没有边界 宁可多提醒也不要漏`() {
        // 与后端 `parse_iso_date` 同一套兜底：解析不了 = 没有边界。
        val rule = RepeatRule(startDate = "2026/10/01", endDate = "2026-13-01")
        assertTrue(rule.dosesOn(date("2026-10-07")))
    }

    // ---------- nextDoseOnOrAfter ----------

    @Test
    fun `每天的下一次就是当天`() {
        assertEquals(date("2026-10-07"), daily.nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `每周五的下一次是这周五`() {
        assertEquals(date("2026-10-09"), weekly(5).nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `每周一的下一次要等下周一`() {
        // 同一周内找不到就 +7 天。
        assertEquals(date("2026-10-12"), weekly(1).nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `每周日的下一次是本周日`() {
        assertEquals(date("2026-10-11"), weekly(7).nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `每 2 天的下一次按锚点对齐`() {
        val rule = interval(2, "2026-10-05")
        assertEquals(date("2026-10-07"), rule.nextDoseOnOrAfter(date("2026-10-06")))
        assertEquals(date("2026-10-07"), rule.nextDoseOnOrAfter(date("2026-10-07")))
        assertEquals(date("2026-10-09"), rule.nextDoseOnOrAfter(date("2026-10-08")))
    }

    @Test
    fun `开始日在未来时返回开始日 不能是 null`() {
        // ⚠️ 返回 null 会被上层当成「排不了闹钟」→ 撤闹钟 → 永远不响。
        val rule = RepeatRule(startDate = "2026-10-08")
        assertEquals(date("2026-10-08"), rule.nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `开始日在未来时 相位按开始日对齐`() {
        val rule = interval(2, "2026-10-09")
        assertEquals(date("2026-10-09"), rule.nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `过了结束日返回 null`() {
        val rule = RepeatRule(endDate = "2026-10-06")
        assertNull(rule.nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `每周没选星期返回 null`() {
        assertNull(RepeatRule(type = RepeatType.WEEKLY).nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `间隔小于 1 返回 null`() {
        assertNull(interval(0, "2026-10-05").nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `结束日早于开始日返回 null`() {
        val rule = RepeatRule(startDate = "2026-10-07", endDate = "2026-10-06")
        assertNull(rule.nextDoseOnOrAfter(date("2026-10-07")))
    }

    @Test
    fun `算出来的日子超过结束日也算不会再命中`() {
        val rule = RepeatRule(
            type = RepeatType.WEEKLY,
            daysOfWeek = setOf(5),
            endDate = "2026-10-08",
        )
        // 下一个周五是 10-09，已经过了结束日。
        assertNull(rule.nextDoseOnOrAfter(date("2026-10-07")))
    }

    // ---------- 归一化 ----------

    @Test
    fun `每天的间隔恒为 1 星期清空`() {
        val normalized = RepeatRule(
            type = RepeatType.DAILY,
            daysOfWeek = setOf(1, 3),
            intervalDays = 5,
        ).normalized()

        assertEquals(RepeatType.DAILY, normalized.type)
        assertEquals(1, normalized.intervalDays)
        assertTrue(normalized.daysOfWeek.isEmpty())
    }

    @Test
    fun `每周的间隔恒为 1`() {
        val normalized = weekly(1, 3, 5).copy(intervalDays = 9).normalized()

        assertEquals(1, normalized.intervalDays)
        assertEquals(setOf(1, 3, 5), normalized.daysOfWeek)
    }

    @Test
    fun `每 N 天的星期清空`() {
        val normalized = interval(3, "2026-10-05").copy(daysOfWeek = setOf(1)).normalized()

        assertEquals(RepeatType.INTERVAL, normalized.type)
        assertTrue(normalized.daysOfWeek.isEmpty())
        assertEquals(3, normalized.intervalDays)
    }

    @Test
    fun `星期按升序 顺序无关`() {
        // 后端把星期去重并按升序返回：「三五周一」与「周一三五」是同一条规则。
        val normalized = weekly(5, 3, 1).normalized()

        assertEquals(listOf(1, 3, 5), normalized.daysOfWeek.sorted())
        assertEquals(weekly(1, 3, 5).normalized(), normalized)
    }

    // ---------- 紧凑编码（给闹钟用） ----------

    @Test
    fun `每天的编码`() {
        assertEquals("d||1||", daily.key())
    }

    @Test
    fun `每周的编码`() {
        assertEquals("w|1,3,5|1||", weekly(5, 3, 1).key())
    }

    @Test
    fun `每 N 天的编码带上锚点`() {
        assertEquals("i||2|2026-11-28|", interval(2, "2026-11-28").key())
    }

    @Test
    fun `编码必须带上结束日`() {
        // 漏了结束日：用户改了结束日期就看不出规则变了 → 已过期的计划还在响。
        val rule = weekly(1, 3, 5).copy(endDate = "2026-12-05")

        assertEquals("w|1,3,5|1||2026-12-05", rule.key())
    }

    @Test
    fun `编码能原样解回来`() {
        val rules = listOf(
            daily,
            weekly(1, 3, 5),
            interval(2, "2026-11-28"),
            weekly(1).copy(startDate = "2026-10-01", endDate = "2026-12-05"),
        )

        for (rule in rules) {
            assertEquals(rule.normalized(), RepeatRule.decode(rule.key()))
        }
    }

    @Test
    fun `解不出来时返回 null 不能回退成每天`() {
        // 回退成「每天」会给非服药日排上闹钟。
        assertNull(RepeatRule.decode(null))
        assertNull(RepeatRule.decode(""))
        assertNull(RepeatRule.decode("   "))
        assertNull(RepeatRule.decode("看不懂"))
        assertNull(RepeatRule.decode("d||1|"))          // 段数不对
        assertNull(RepeatRule.decode("x||1||"))         // 类型不认识
        assertNull(RepeatRule.decode("d|abc|1||"))      // 星期不是数字
        assertNull(RepeatRule.decode("d||x||"))         // 间隔不是数字
        assertNull(RepeatRule.decode("w||1||"))         // 每周没选星期
        assertNull(RepeatRule.decode("i||0|2026-10-05|")) // 间隔小于 1
        assertNull(RepeatRule.decode("d||1|2026-13-01|")) // 日期不存在
        assertNull(RepeatRule.decode("d||1|2026-10-07|2026-10-06|")) // 结束早于开始
    }

    @Test
    fun `解出来的规则必须与后端一样挑得干净`() {
        // 解码器比后端宽 → 解出来的规则**永远不命中**，却又看不出哪里不对：
        // 星期只能是 1..7（后端 `days_of_week 只能是 1..7`），
        // 间隔天数必须 >= 2（后端 `interval_days 必须 >= 2`）。
        assertNull(RepeatRule.decode("w|8|1||"))         // 星期越界
        assertNull(RepeatRule.decode("w|0|1||"))         // 星期越界
        assertNull(RepeatRule.decode("i||1|2026-10-05|")) // 间隔小于 2
    }

    @Test
    fun `解出来的规则是归一化过的`() {
        // 归一化前后的形态不同 → 与远端比对会判成「漂移」，
        // 每 60 秒推一次 PUT，永远推不完。
        val decoded = RepeatRule.decode("d|1,3|5||")

        assertEquals(RepeatRule(), decoded)
        assertEquals("d||1||", decoded?.key())
    }

    // ---------- 切换类型与改开始日期 ----------

    @Test
    fun `切到每 N 天时补上开始日期作为锚点`() {
        // 没有锚点算不出相位 → 本地会退化成「每天」，后端也会拒
        // （`interval 必须给出 start_date 作为锚点`）。
        val switched = RepeatRule().asType(RepeatType.INTERVAL, "2026-11-30")

        assertEquals(RepeatType.INTERVAL, switched.type)
        assertEquals("2026-11-30", switched.startDate)
        assertEquals(2, switched.intervalDays)
    }

    @Test
    fun `切回每天时保留已有的开始日期`() {
        val rule = interval(3, "2026-11-30")

        val switched = rule.asType(RepeatType.DAILY, "2026-12-01")

        assertEquals(RepeatType.DAILY, switched.type)
        assertEquals("2026-11-30", switched.startDate)
    }

    @Test
    fun `改开始日期时把早于它的结束日期钳到开始日期`() {
        // 留下「结束早于开始」这种规则 → 后端拒（422），本地却已经存下来了。
        val rule = weekly(1).copy(startDate = "2026-11-01", endDate = "2026-11-20")

        val moved = rule.withStartDate("2026-12-01")

        assertEquals("2026-12-01", moved.startDate)
        assertEquals("2026-12-01", moved.endDate)
    }

    @Test
    fun `改开始日期时不动比它晚的结束日期`() {
        val rule = weekly(1).copy(startDate = "2026-11-01", endDate = "2026-11-20")

        val moved = rule.withStartDate("2026-11-10")

        assertEquals("2026-11-10", moved.startDate)
        assertEquals("2026-11-20", moved.endDate)
    }

    // ---------- 中文描述 ----------

    @Test
    fun `描述`() {
        assertEquals("每天", daily.describe())
        assertEquals("每周一三五", weekly(1, 3, 5).describe())
        assertEquals("每周一三五", weekly(5, 3, 1).describe())
        assertEquals("每 2 天", interval(2, "2026-11-28").describe())
    }

    @Test
    fun `描述带上结束日`() {
        val rule = weekly(1, 3, 5).copy(endDate = "2026-12-05")

        assertEquals("每周一三五（至 2026-12-05）", rule.describe())
    }
}
