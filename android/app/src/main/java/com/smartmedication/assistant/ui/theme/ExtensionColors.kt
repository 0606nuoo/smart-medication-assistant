package com.smartmedication.assistant.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * M3 基线色板**没有** success / warning 角色，而服药状态必须一眼分清：
 * 「已完成」「待完成」「延迟完成」「未确认」四态不能长得一样。
 *
 * 这里扩展两个角色（绿=已完成、琥珀=延迟完成），
 * 另外两态直接用色板自带的 `onSurfaceVariant` / `secondary`，不硬编码。
 *
 * 颜色的**原始值**在 [StatusPalette]，对比度由 `StatusContrastTest` 钉住。
 */
@Immutable
data class SmaExtendedColors(
    /** 已完成。 */
    val success: Color,
    /** 延迟完成。 */
    val warning: Color,
)

/** 浅色底上的扩展色。 */
val LightExtendedColors = SmaExtendedColors(
    success = Color(StatusPalette.SUCCESS_LIGHT),
    warning = Color(StatusPalette.WARNING_LIGHT),
)

/** 深色底上的扩展色。 */
val DarkExtendedColors = SmaExtendedColors(
    success = Color(StatusPalette.SUCCESS_DARK),
    warning = Color(StatusPalette.WARNING_DARK),
)

/**
 * 扩展色的读取入口。
 *
 * 由 [SmaTheme] 按深浅色提供；读的时候拿不到就退回浅色值，
 * 免得在没包主题的测试里直接崩掉。
 */
val LocalSmaExtendedColors = staticCompositionLocalOf { LightExtendedColors }
