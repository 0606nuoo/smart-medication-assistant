package com.smartmedication.assistant.ui.records

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 服药记录弹层的空态文案。
 *
 * ⚠️ 空态不能只说一句「暂无记录」就完了：
 * 老人看到它会以为"这个功能坏了"，或者"我是不是忘了什么"。
 * 要说清**记录是怎么来的**，再给一个**现在能做什么**的出口。
 */
class RecordsDisplayTest {

    @Test
    fun `空态要说明记录是怎么来的`() {
        assertTrue(
            "要说清记录是吃了药之后才有的",
            recordsEmptySubtitle().contains("已服用"),
        )
    }

    @Test
    fun `空态要给一个能回到今天计划的出口`() {
        assertEquals("回到今天的计划", recordsEmptyAction())
    }
}
