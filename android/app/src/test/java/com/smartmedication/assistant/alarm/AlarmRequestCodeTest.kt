package com.smartmedication.assistant.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PendingIntent 的请求码。
 *
 * 请求码只是"去重键"，**身份靠 intent 的 action 与 extras**。
 * 所以：
 * - 每日提醒与稍后提醒**可以同码**（action 不同就是两个 PendingIntent）；
 * - 但同码就意味着不能再用 `planId + 100000` 那种偏移——那会造成跨计划的号码撞车
 *   （plan 1 的稍后提醒码 100001 == plan 100001 的每日提醒码），
 *   只是靠 action 侥幸没出事。
 */
class AlarmRequestCodeTest {

    @Test
    fun `请求码就是本地计划 id`() {
        assertEquals(1, ReminderScheduler.dailyRequestCode(1L))
        assertEquals(42, ReminderScheduler.dailyRequestCode(42L))
    }

    @Test
    fun `稍后提醒与每日提醒同码`() {
        assertEquals(
            ReminderScheduler.dailyRequestCode(7L),
            ReminderScheduler.snoozeRequestCode(7L),
        )
    }

    @Test
    fun `两者靠 action 区分开`() {
        assertNotEquals(
            "action 不同才是两个 PendingIntent 的保证",
            ReminderScheduler.ACTION_DAILY,
            ReminderScheduler.ACTION_SNOOZE,
        )
    }

    @Test
    fun `越界的本地 id 被拦下来`() {
        // 请求码是 Int，超了就排不了闹钟——宁可报错也不要静默截断。
        var threw = false
        try {
            ReminderScheduler.dailyRequestCode(MAX_PLAN_LOCAL_ID + 1)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("越界的本地 id 必须被拦下来", threw)
    }

    @Test
    fun `上界本身是合法的`() {
        assertEquals(
            Int.MAX_VALUE,
            ReminderScheduler.dailyRequestCode(MAX_PLAN_LOCAL_ID),
        )
    }

    @Test
    fun `通知槽位号拒绝越界的本地 id`() {
        // 通知 id 也只能是 Int；静默截断会撤掉别的计划的通知。
        var threw = false
        try {
            reminderSlotId(MAX_PLAN_LOCAL_ID + 1)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("越界的本地 id 必须被拦下来", threw)
    }

    @Test
    fun `通知槽位号与每日请求码相同`() {
        assertEquals(
            ReminderScheduler.dailyRequestCode(7L),
            reminderSlotId(7L),
        )
    }

    /**
     * 稍后提醒顶替每日闹钟时，靠的就是「同码不同 action」。
     *
     * 撤每日闹钟（action = DAILY）必须碰不到稍后提醒（action = SNOOZE）——
     * 否则「稍后提醒」会被自己撤掉，永远不响。
     * 反过来也一样：稍后提醒的 PendingIntent 不能覆盖每日闹钟的。
     */
    @Test
    fun `撤每日闹钟碰不到稍后提醒`() {
        assertEquals(
            ReminderScheduler.dailyRequestCode(7L),
            ReminderScheduler.snoozeRequestCode(7L),
        )
        assertNotEquals(
            "action 必须不同，否则两个 PendingIntent 是同一个",
            ReminderScheduler.ACTION_DAILY,
            ReminderScheduler.ACTION_SNOOZE,
        )
    }
}
