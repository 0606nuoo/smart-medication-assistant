package com.smartmedication.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * 应用主题。
 *
 * 视觉基线：**完全贴合 Android 17 原生 Material 3**，不启用动态取色（Monet），
 * 深浅两套配色由这里固定给出。
 *
 * 当前是 Phase 0 的占位版本：直接用 Material 3 的基线色板，
 * 品牌色、字号阶梯、按钮尺寸在 Phase 5 视觉定稿时统一替换。
 *
 * 关于 Expressive：material3 **1.4.0**（本工程 Compose BOM 锁定的稳定版）里
 * `MaterialExpressiveTheme` / `MotionScheme.expressive()` / expressive 圆角
 * 全部是 `internal`，公开可用的只有这里的 `MaterialTheme(colorScheme, shapes, typography)`。
 * 真正的 Expressive 公开组件（SplitButton / LoadingIndicator / ButtonGroup 等）
 * 在 material3 1.5.0-beta02 才公开 —— 是否切到那个 beta 版留到 Phase 5 视觉定稿时决定。
 */
@Composable
fun SmaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme(),
        typography = SmaTypography,
        content = content,
    )
}
