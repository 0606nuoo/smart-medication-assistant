package com.smartmedication.assistant.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态色的**对比度守卫**。
 *
 * 归档的 Flutter 版在 `contrast_test.dart` 里就把 WCAG AA 的 4.5:1 钉住了
 * （正文对比度，实测相机预览区 13.26:1 / 9.57:1），原生版却一个对比度断言都没有。
 * 这一条补回来——状态色是老人扫一眼就要读的字，**看不清就等于没有**。
 *
 * 公式按 WCAG 2.x：
 * - 相对亮度 L = 0.2126 R + 0.7152 G + 0.0722 B（每通道先做线性化）
 * - 对比度 = (L1 + 0.05) / (L2 + 0.05)，L1 取亮的那边
 */
class StatusContrastTest {

    @Test
    fun `浅色底上四种状态的对比度都过 WCAG AA`() {
        val scheme = lightColorScheme()
        assertContrast(scheme, StatusPalette.SUCCESS_LIGHT, "已完成（绿）")
        assertContrast(scheme, StatusPalette.WARNING_LIGHT, "延迟完成（琥珀）")
        assertContrast(scheme, scheme.onSurfaceVariant.toArgb(), "待完成（onSurfaceVariant）")
        assertContrast(scheme, scheme.secondary.toArgb(), "未确认（secondary）")
    }

    @Test
    fun `深色底上四种状态的对比度都过 WCAG AA`() {
        val scheme = darkColorScheme()
        assertContrast(scheme, StatusPalette.SUCCESS_DARK, "已完成（绿）")
        assertContrast(scheme, StatusPalette.WARNING_DARK, "延迟完成（琥珀）")
        assertContrast(scheme, scheme.onSurfaceVariant.toArgb(), "待完成（onSurfaceVariant）")
        assertContrast(scheme, scheme.secondary.toArgb(), "未确认（secondary）")
    }

    /**
     * 状态色压在实际列表底色（surface）上时必须够清楚。
     *
     * 列表项没有自己的底色，`ListItem` 用的是 `surface`，
     * 所以拿 surface 当底色算就是真实情况。
     */
    private fun assertContrast(scheme: ColorScheme, fg: Int, what: String) {
        val ratio = contrastRatio(fg, scheme.surface.toArgb())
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
