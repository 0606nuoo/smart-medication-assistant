package com.smartmedication.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * 应用主题。
 *
 * 视觉基线：**完全贴合 Android 17 原生 Material 3**，不启用动态取色（Monet），
 * 深浅两套配色由这里固定给出。
 *
 * 视觉定稿（Phase 6）已定：配色保持 M3 基线紫、字号保持 M3 默认 + 三档可调、
 * material3 保持 1.4.0 稳定版。只在色板之外**扩展**了两个状态色
 * （成功绿 / 延迟琥珀），见 [SmaExtendedColors]。
 *
 * 关于 Expressive：material3 **1.4.0**（本工程 Compose BOM 锁定的稳定版）里
 * `MaterialExpressiveTheme` / `MotionScheme.expressive()` / expressive 圆角
 * 全部是 `internal`，公开可用的只有这里的 `MaterialTheme(colorScheme, shapes, typography)`。
 * 真正的 Expressive 公开组件（SplitButton / LoadingIndicator / ButtonGroup 等）
 * 在 material3 1.5.0-beta02 才公开 —— 定稿时决定**不切** beta 版：
 * 服药提醒的核心价值是"到点必响"，不在观感，而 beta 的 API 还会变。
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
            colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme(),
            typography = SmaTypography,
            content = content,
        )
    }
}
