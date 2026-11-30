package com.smartmedication.assistant.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态色的**对比度守卫**。
 *
 * Flutter 时代的客户端在 `contrast_test.dart` 里就把 WCAG AA 的 4.5:1 钉住了
 * （正文对比度，实测相机预览区 13.26:1 / 9.57:1），原生版却一个对比度断言都没有。
 * 这一条补回来——状态色是老人扫一眼就要读的字，**看不清就等于没有**。
 *
 * 公式按 WCAG 2.x：
 * - 相对亮度 L = 0.2126 R + 0.7152 G + 0.0722 B（每通道先做线性化）
 * - 对比度 = (L1 + 0.05) / (L2 + 0.05)，L1 取亮的那边
 */
class StatusContrastTest {

    @Test
    fun `浅色底上三种状态的对比度都过 WCAG AA`() {
        // 断言的是 **App 真正画出来的颜色**：底色是 Pixel 卡片底色，
        // 「待完成」用的是 Pixel 的 onSurfaceVariant。
        // 断言 M3 基线色的话，这条护栏就是空的——把 Pixel 的副标题色改暗，
        // 测试照样绿，界面上的「待完成」却已经看不清了。
        assertContrast(PixelPalette.SURFACE_LIGHT, StatusPalette.SUCCESS_LIGHT, "已完成（绿）")
        assertContrast(PixelPalette.SURFACE_LIGHT, StatusPalette.WARNING_LIGHT, "延迟完成（琥珀）")
        assertContrast(
            PixelPalette.SURFACE_LIGHT,
            PixelPalette.ON_SURFACE_VARIANT_LIGHT,
            "待完成（onSurfaceVariant）",
        )
    }

    @Test
    fun `深色底上三种状态的对比度都过 WCAG AA`() {
        assertContrast(PixelPalette.SURFACE_DARK, StatusPalette.SUCCESS_DARK, "已完成（绿）")
        assertContrast(PixelPalette.SURFACE_DARK, StatusPalette.WARNING_DARK, "延迟完成（琥珀）")
        assertContrast(
            PixelPalette.SURFACE_DARK,
            PixelPalette.ON_SURFACE_VARIANT_DARK,
            "待完成（onSurfaceVariant）",
        )
    }

    /**
     * 状态色压在实际列表底色（surface）上时必须够清楚。
     *
     * 列表项没有自己的底色，分组卡片用的是 `surface`（Pixel 卡片底色），
     * 所以拿卡片底色算就是真实情况。
     */
    private fun assertContrast(surface: Int, fg: Int, what: String) {
        val ratio = contrastRatio(fg, surface)
        assertTrue(
            "$what 在此底色上的对比度只有 ${"%.2f".format(ratio)}:1，达不到 4.5:1",
            ratio >= MIN_CONTRAST,
        )
    }

    companion object {
        /** WCAG AA 对正文的要求。 */
        private const val MIN_CONTRAST = 4.5

        /** WCAG 2.x 相对亮度。 */
        fun relativeLuminance(argb: Int): Double {
            fun channel(value: Int): Double {
                val c = value / 255.0
                return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            val r = channel((argb shr 16) and 0xFF)
            val g = channel((argb shr 8) and 0xFF)
            val b = channel(argb and 0xFF)
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }

        /** WCAG 2.x 对比度。 */
        fun contrastRatio(fg: Int, bg: Int): Double {
            val l1 = relativeLuminance(fg)
            val l2 = relativeLuminance(bg)
            val lighter = maxOf(l1, l2)
            val darker = minOf(l1, l2)
            return (lighter + 0.05) / (darker + 0.05)
        }
    }
}
