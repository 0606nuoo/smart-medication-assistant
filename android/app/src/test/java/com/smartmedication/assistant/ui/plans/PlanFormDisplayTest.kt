package com.smartmedication.assistant.ui.plans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「还没保存，确定放弃吗？」那个确认框的文案。
 *
 * 抽成纯函数是为了能在 JVM 单测里钉住它们——
 * 这些话是给老人看的，写错了没人会拦。
 */
class PlanFormDisplayTest {

    @Test
    fun `放弃确认要说清还没保存`() {
        assertEquals("还没保存", discardConfirmTitle())
        assertTrue(
            "要说明会丢掉刚填的内容",
            discardConfirmMessage().contains("还没保存"),
        )
    }

    @Test
    fun `放弃确认的那颗键要说清是放弃`() {
        // 「确定」太含糊——老人会以为那是「确定保存」。
        assertEquals("放弃修改", discardConfirmAction())
    }
}
