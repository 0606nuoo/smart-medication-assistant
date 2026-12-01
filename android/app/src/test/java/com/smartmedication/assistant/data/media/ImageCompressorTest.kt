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
    fun `缩放在旋转之前 内存峰值低得多`() {
        // ⚠️ **12MP 手机照片（4032×3024）**在老年机（64–128MB heap）上
        // 「拍照识别时闪退」的直接来源是**内存峰值**，不是采样不够狠。
        //
        // 采样只能按 2 的幂（`inSampleSize` 的限制），所以 4032 长边
        // 最优就是采 2 倍 → 2016×1512 ≈ 3MP ≈ 12.2MB（ARGB_8888）。
        // 再采一次（1008）就小于 1280 了，缩回去要放大量，画质反而更差。
        //
        // 真正的峰值来自**顺序**：
        // - 原来：解码 3MP → **EXIF 旋转（再分配一张 3MP）** → 缩放 → 峰值 **24MB**
        // - 现在：解码 3MP → **缩放到 1280** → 旋转（小图）→ 峰值 **约 17MB**
        //
        // 差的那 7MB 在 64MB heap 的机器上是「有余」与「OOM」的区别。
        val source = 4032 * 3024
        val sampled = 2016 * 1512

        val rotateFirst = peakBytes(source = sampled, rotated = sampled)
        val scaleFirst = peakBytes(source = sampled, rotated = 1280 * 960)

        assertTrue(
            "先缩放再旋转的峰值（$scaleFirst）必须小于先旋转再缩放（$rotateFirst）",
            scaleFirst < rotateFirst,
        )
        // 24MB → 约 17MB。
        assertEquals(
            "先缩放再旋转：峰值应约 17MB（3MP 的源图 + 1.2MP 的旋转图）",
            (2016 * 1512 * 4) + (1280 * 960 * 4),
            scaleFirst,
        )
    }

    @Test
    fun `小图不采样`() {
        // 比目标边长还小的图：采样会把画质弄丢。
        assertEquals(1, calculateInSampleSizeForTest(800, 600, MAX_EDGE))
    }

    @Test
    fun `两倍长边恰好采样成一半`() {
        assertEquals(2, calculateInSampleSizeForTest(2560, 1920, MAX_EDGE))
    }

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
