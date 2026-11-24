package com.smartmedication.assistant.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 压缩决策（纯函数部分）。
 *
 * 只测"下一轮该怎么压"：这些数字错了就是照片传不上去、
 * 或者传上去一张糊得认不出药片的图。
 */
class ImageCompressorTest {

    @Test
    fun `体积达标时不用再压`() {
        assertNull(nextCompressionStep(currentMaxEdge = 1280, encodedBytes = MAX_BYTES, usedSteps = 0))
        assertNull(nextCompressionStep(currentMaxEdge = 1280, encodedBytes = 1024, usedSteps = 3))
    }

    @Test
    fun `超限时先降质量不缩边`() {
        // 已经压过一轮（85 质量）还超 → 下一轮降到 75，但先不缩边。
        val step = nextCompressionStep(
            currentMaxEdge = 1280,
            encodedBytes = MAX_BYTES + 1,
            usedSteps = 1,
        )

        assertNotNull(step)
        assertEquals(75, step!!.quality)
        assertNull("还没到缩边的时候只降质量", step.targetEdge)
    }

    @Test
    fun `第一轮是 85 质量且不缩边`() {
        val step = nextCompressionStep(
            currentMaxEdge = 1280,
            encodedBytes = MAX_BYTES + 1,
            usedSteps = 0,
        )

        assertEquals(85, step?.quality)
        assertNull(step?.targetEdge)
    }

    @Test
    fun `质量一路降到 65`() {
        val second = nextCompressionStep(1280, MAX_BYTES + 1, usedSteps = 1)
        val third = nextCompressionStep(1280, MAX_BYTES + 1, usedSteps = 2)

        assertEquals(75, second?.quality)
        assertEquals(65, third?.quality)
    }

    @Test
    fun `质量用完还超就缩边`() {
        val step = nextCompressionStep(
            currentMaxEdge = 1280,
            encodedBytes = MAX_BYTES + 1,
            usedSteps = 3,
        )

        assertNotNull(step)
        assertEquals("质量不再往下掉", 65, step!!.quality)
        assertEquals(1088, step.targetEdge)
    }

    @Test
    fun `缩边后长边不会小于 640`() {
        // 再小就认不出药片了，宁可超体积也不能压到这么小。
        val step = nextCompressionStep(
            currentMaxEdge = 700,
            encodedBytes = MAX_BYTES + 1,
            usedSteps = 3,
        )

        assertEquals(640, step?.targetEdge)
    }

    @Test
    fun `缩边后的长边不会超过上限`() {
        val step = nextCompressionStep(
            currentMaxEdge = MAX_EDGE,
            encodedBytes = MAX_BYTES + 1,
            usedSteps = 3,
        )

        assertTrue("缩边后必须还是 ≤ 上限", step!!.targetEdge!! <= MAX_EDGE)
    }

    @Test
    fun `质量降级有下限不会无限降`() {
        var step = nextCompressionStep(1280, MAX_BYTES + 1, usedSteps = 2)
        assertEquals(65, step?.quality)
        step = nextCompressionStep(1280, MAX_BYTES + 1, usedSteps = 3)
        assertEquals(65, step?.quality)
    }

    @Test
    fun `最多压四轮`() {
        assertNull(nextCompressionStep(1280, MAX_BYTES + 1, usedSteps = MAX_ATTEMPTS))
    }
}
