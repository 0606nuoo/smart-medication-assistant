package com.smartmedication.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态枚举。
 *
 * 数据库没有 CHECK 约束，未知字符串一定会漏进来——所以"兜底"是必须的行为，
 * 而不是可选的防御。
 */
class DoseStatusTest {

    @Test
    fun `四个取值与状态契约一致`() {
        assertEquals(
            listOf("pending", "completed", "delayed", "unconfirmed"),
            DoseStatus.entries.map { it.wire },
        )
    }

    @Test
    fun `已知值原样映射`() {
        assertEquals(DoseStatus.PENDING, DoseStatus.fromWire("pending"))
        assertEquals(DoseStatus.COMPLETED, DoseStatus.fromWire("completed"))
        assertEquals(DoseStatus.DELAYED, DoseStatus.fromWire("delayed"))
        assertEquals(DoseStatus.UNCONFIRMED, DoseStatus.fromWire("unconfirmed"))
    }

    @Test
    fun `未知值兜底为 pending 而不是崩掉`() {
        assertEquals(DoseStatus.PENDING, DoseStatus.fromWire("something_new"))
        assertEquals(DoseStatus.PENDING, DoseStatus.fromWire(""))
    }

    @Test
    fun `pending 与 unconfirmed 都未完成`() {
        assertFalse(DoseStatus.PENDING.isCompleted)
        assertFalse(DoseStatus.UNCONFIRMED.isCompleted)
    }

    @Test
    fun `completed 与 delayed 都算已完成`() {
        assertTrue(DoseStatus.COMPLETED.isCompleted)
        assertTrue(DoseStatus.DELAYED.isCompleted)
    }

    @Test
    fun `落盘用的字符串与线上契约一致`() {
        // 本地库要落盘，序列化出来的值必须还是后端认得的那几个字符串。
        assertEquals(
            listOf("pending", "completed", "delayed", "unconfirmed"),
            DoseStatus.entries.map { status ->
                kotlinx.serialization.json.Json.encodeToString(
                    DoseStatus.serializer(),
                    status,
                ).trim('"')
            },
        )
    }

    @Test
    fun `界面上 unconfirmed 显示待确认 pending 显示待完成`() {
        assertEquals("待完成", DoseStatus.PENDING.label)
        assertEquals("待确认", DoseStatus.UNCONFIRMED.label)
        assertEquals("已完成", DoseStatus.COMPLETED.label)
        assertEquals("延迟完成", DoseStatus.DELAYED.label)
    }
}
