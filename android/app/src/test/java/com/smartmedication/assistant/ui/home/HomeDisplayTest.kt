package com.smartmedication.assistant.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 首页上「这一顿是几点」的两句文案。
 *
 * 抽成纯函数是为了能在 JVM 单测里钉住它们——
 * 界面上的话是给老人看的，写错了没人会拦。
 */
class HomeDisplayTest {

    // ---------- 今日空态：两种情况必须分开 ----------

    @Test
    fun `一条计划都没有时是「还没有计划」`() {
        // ⚠️ **「没有计划」和「今天不是服药日」是两件事**：
        // 前者要引导老人去建计划，后者要告诉他「今天不用吃、下次是几号」。
        // 混成一句「今日暂无计划」= 替老人断言了一件没确定的事。
        val state = todayEmptyState(
            hasPlans = false,
            nextDoseDate = null,
        )

        assertEquals(TodayEmptyState.NO_PLANS, state)
    }

    @Test
    fun `有计划但今天不是服药日时是「今天不用吃」`() {
        val state = todayEmptyState(
            hasPlans = true,
            nextDoseDate = "2026-12-02",
        )

        assertEquals(TodayEmptyState.NOT_A_DOSE_DAY, state)
    }

    @Test
    fun `没有计划时的文案指向建计划`() {
        // ⚠️ **不能与「下一次服药」卡片的标题重样**：两处都写
        // 「还没有服药计划」，同一个屏幕上出现两遍同一句话，
        // 仪器测试按文字找节点也会撞车。
        // 卡片说「现状」，这一行说「该怎么做」。
        assertEquals(
            "先添加一条计划",
            todayEmptyTitle(TodayEmptyState.NO_PLANS),
        )
    }

    @Test
    fun `没有计划时卡片说现状这一行说该怎么做`() {
        assertEquals(
            "还没有服药计划",
            nextDoseCardTitle(hasPlans = false),
        )
        assertEquals(
            "添加计划后就会显示下一顿",
            nextDoseCardSubtitle(hasPlans = false),
        )
    }

    @Test
    fun `有计划但没有下一顿时卡片只说今天不用吃药`() {
        assertEquals("今天不用吃药", nextDoseCardTitle(hasPlans = true))
        assertNull(nextDoseCardSubtitle(hasPlans = true))
    }

    @Test
    fun `不是服药日时的文案说清今天不用吃`() {
        val title = todayEmptyTitle(TodayEmptyState.NOT_A_DOSE_DAY)

        assertEquals("今天不是服药日", title)
        assertTrue(
            "不能出现「暂无计划」——那是在说「没有计划」，不是「今天不用吃」",
            !title.contains("暂无"),
        )
    }

    @Test
    fun `不是服药日时副标题给出下一次的日期`() {
        assertEquals(
            "下一次服药：12月2日",
            todayEmptySubtitle(TodayEmptyState.NOT_A_DOSE_DAY, nextDoseDate = "2026-12-02"),
        )
    }

    @Test
    fun `没有计划时副标题引导去添加`() {
        assertEquals(
            "点下面「添加服药计划」新建一个",
            todayEmptySubtitle(TodayEmptyState.NO_PLANS, nextDoseDate = null),
        )
    }

    @Test
    fun `没有计划时入口是可点的`() {
        // ⚠️ **空态必须能点**：原来那行写着「在「服药计划」里添加」却不可点，
        // 真正的入口在下面另一张卡——老人第一次用根本不知道要点哪里。
        assertTrue(
            "没有计划时给一颗可点的入口",
            todayEmptyAction(TodayEmptyState.NO_PLANS) != null,
        )
    }

    @Test
    fun `不是服药日时不给添加入口`() {
        // 计划已经有了，给「添加」是错的引导。
        assertNull(todayEmptyAction(TodayEmptyState.NOT_A_DOSE_DAY))
    }

    @Test
    fun `没有计划时下一顿卡说还没有计划`() {
        // ⚠️ 「今天没有要吃的药」是**替老人断言**了一件没确定的事：
        // 一条计划都没有时，先说「还没有计划」——那是事实；
        // 说成「今天不用吃」则是在暗示"药已经安排好了"。
        assertEquals("还没有服药计划", nextDoseCardTitle(hasPlans = false))
    }

    @Test
    fun `有计划但没有下一次时下一顿卡说今天不用吃`() {
        assertEquals("今天不用吃药", nextDoseCardTitle(hasPlans = true))
    }

    @Test
    fun `下一顿卡要告诉老人去哪一行点进去`() {
        // 这张卡**不可点**（入口统一到下面的行），所以得说清楚去哪点——
        // 否则老人对着这张卡按半天，什么也不会发生。
        assertEquals(
            "在下面「今日服药计划」里点那一行进入",
            nextDoseCardGuide(),
        )
    }

    @Test
    fun `开启提醒的入口要说清不开启的后果`() {
        // ⚠️ 老人不点「开启」的常见原因是**不知道不点会怎样**。
        // 只写「开启提醒」四个字，他会当成一条可有可无的建议划过去。
        assertEquals("开启提醒", notificationPromptTitle())
        assertTrue(
            "要说明不开启的后果（收不到提醒）",
            notificationPromptSubtitle().contains("收不到"),
        )
        assertEquals("开启", notificationPromptAction())
    }

    @Test
    fun `推延过就显示推延后的时刻`() {
        assertEquals(
            "08:10",
            displayDoseTime(scheduledTime = "08:00", delayedTime = "08:10"),
        )
    }

    @Test
    fun `没推延就显示原定时刻`() {
        assertEquals(
            "08:00",
            displayDoseTime(scheduledTime = "08:00", delayedTime = null),
        )
    }

    @Test
    fun `推延过要标出原定时刻`() {
        assertEquals(
            "原定 08:00 · 已推迟",
            delayedHint(scheduledTime = "08:00", delayedTime = "08:10"),
        )
    }

    @Test
    fun `没推延就没有这行说明`() {
        assertNull(delayedHint(scheduledTime = "08:00", delayedTime = null))
    }
}
