package com.smartmedication.assistant.data.repo

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * 「确认服用」这四步的顺序。
 *
 * 四步各有各的用处，顺序也不能乱：
 * 记录写上了，这一顿才算真的处理完，通知栏里那条也该撤；
 * 闹钟的撤与重排排在后面——那两件做不成，下一次提醒还得响。
 *
 * 这条顺序**只在这里写一次**（`confirmDose`），两条确认路径
 * （提醒页断网直确认 / 拍照核对页）都走它，所以改一处就够。
 */
class DoseConfirmationTest {

    @Test
    fun `四步的顺序是写记录 撤通知 撤稍后 标记已处理`() = runTest {
        val events = mutableListOf<String>()

        confirmDose(
            writeRecord = { events += "写记录" },
            dismissNotification = { events += "撤通知" },
            cancelSnoozeAlarm = { events += "撤稍后" },
            markHandledToday = { events += "标记已处理" },
        )

        assertEquals(
            listOf("写记录", "撤通知", "撤稍后", "标记已处理"),
            events,
        )
    }

    @Test
    fun `撤通知这一步不能没有`() = runTest {
        var dismissed = 0

        confirmDose(
            writeRecord = {},
            dismissNotification = { dismissed++ },
            cancelSnoozeAlarm = {},
            markHandledToday = {},
        )

        assertEquals("确认服用后必须撤掉通知栏里那条提醒", 1, dismissed)
    }

    @Test
    fun `写记录失败时异常要往上抛 后面的步骤都不做`() = runTest {
        val events = mutableListOf<String>()
        var thrown: IllegalStateException? = null

        try {
            confirmDose(
                writeRecord = {
                    events += "写记录"
                    throw IllegalStateException("本地库写不进去")
                },
                dismissNotification = { events += "撤通知" },
                cancelSnoozeAlarm = { events += "撤稍后" },
                markHandledToday = { events += "标记已处理" },
            )
        } catch (e: IllegalStateException) {
            thrown = e
        }

        // 异常必须传到调用方：吞掉的话，界面会说「已记录」，
        // 而本地库里一条记录都没有——老人被告知记下了，其实没记。
        assertNotNull("写记录失败必须往上抛", thrown)
        assertEquals("本地库写不进去", thrown?.message)
        assertEquals(
            "记录没写上就不该撤通知、撤闹钟——那会让这一顿变成没人记过的服用",
            listOf("写记录"),
            events,
        )
    }
}
