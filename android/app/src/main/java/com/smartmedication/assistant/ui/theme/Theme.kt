package com.smartmedication.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 应用主题。
 *
 * 视觉基线：**Pixel 风格的系统设置页**——浅灰页面底色、白色圆角分组卡片、
 * 圆形彩色图标片。配色由应用固定给出，**不启用动态取色（Monet）**。
 *
 * 关于 Expressive：material3 **1.4.0**（本工程 Compose BOM 锁定的稳定版）里
 * `MaterialExpressiveTheme` / `MotionScheme.expressive()` / expressive 圆角
 * 全部是 `internal`，公开可用的只有这里的 `MaterialTheme(colorScheme, shapes, typography)`。
 * 真正的 Expressive 公开组件（SplitButton / LoadingIndicator / ButtonGroup 等）
 * 在 material3 1.5.0-beta02 才公开 —— 定稿时决定**不切** beta 版：
 * 服药提醒的核心价值是"到点必响"，不在观感，而 beta 的 API 还会变。
 * Pixel 风格靠自绘的分组卡片与图标片实现，不需要 Expressive。
 */
@Composable
fun SmaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalSmaExtendedColors provides
            if (darkTheme) DarkExtendedColors else LightExtendedColors,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) darkPixelColorScheme() else lightPixelColorScheme(),
            shapes = PixelShapes,
            typography = SmaTypography,
            content = content,
        )
    }
}

/** 浅色配色。 */
private fun lightPixelColorScheme() = lightColorScheme(
    primary = Color(PixelPalette.PRIMARY_LIGHT),
    onPrimary = Color(PixelPalette.ON_PRIMARY_LIGHT),
    primaryContainer = Color(PixelPalette.PRIMARY_CONTAINER_LIGHT),
    onPrimaryContainer = Color(PixelPalette.ON_PRIMARY_CONTAINER_LIGHT),
    background = Color(PixelPalette.BACKGROUND_LIGHT),
    onBackground = Color(PixelPalette.ON_SURFACE_LIGHT),
    surface = Color(PixelPalette.SURFACE_LIGHT),
    onSurface = Color(PixelPalette.ON_SURFACE_LIGHT),
    surfaceVariant = Color(PixelPalette.PRIMARY_CONTAINER_LIGHT),
    onSurfaceVariant = Color(PixelPalette.ON_SURFACE_VARIANT_LIGHT),
    surfaceContainer = Color(PixelPalette.SURFACE_LIGHT),
    surfaceContainerLow = Color(PixelPalette.SURFACE_LIGHT),
    surfaceContainerHigh = Color(PixelPalette.SURFACE_LIGHT),
    outline = Color(PixelPalette.DIVIDER_LIGHT),
    outlineVariant = Color(PixelPalette.DIVIDER_LIGHT),
    error = Color(PixelPalette.ERROR_LIGHT),
)

/** 深色配色。 */
private fun darkPixelColorScheme() = darkColorScheme(
    primary = Color(PixelPalette.PRIMARY_DARK),
    onPrimary = Color(PixelPalette.ON_PRIMARY_DARK),
    primaryContainer = Color(PixelPalette.PRIMARY_CONTAINER_DARK),
    onPrimaryContainer = Color(PixelPalette.ON_PRIMARY_CONTAINER_DARK),
    background = Color(PixelPalette.BACKGROUND_DARK),
    onBackground = Color(PixelPalette.ON_SURFACE_DARK),
    surface = Color(PixelPalette.SURFACE_DARK),
    onSurface = Color(PixelPalette.ON_SURFACE_DARK),
    surfaceVariant = Color(PixelPalette.PRIMARY_CONTAINER_DARK),
    onSurfaceVariant = Color(PixelPalette.ON_SURFACE_VARIANT_DARK),
    surfaceContainer = Color(PixelPalette.SURFACE_DARK),
    surfaceContainerLow = Color(PixelPalette.SURFACE_DARK),
    surfaceContainerHigh = Color(PixelPalette.SURFACE_DARK),
    outline = Color(PixelPalette.DIVIDER_DARK),
    outlineVariant = Color(PixelPalette.DIVIDER_DARK),
    error = Color(PixelPalette.ERROR_DARK),
)

/**
 * 圆角。
 *
 * 原来**根本没定义 shapes**（`MaterialTheme` 调用时不传 `shapes`），
 * 全走 M3 默认（最大 28dp，卡片看起来还是方的）。Pixel 风格要求：
 * 卡片 28dp、行内容 16dp、小控件 12dp。
 */
private val PixelShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(28.dp),
)
