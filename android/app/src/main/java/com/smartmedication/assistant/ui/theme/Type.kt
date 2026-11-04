package com.smartmedication.assistant.ui.theme

import androidx.compose.material3.Typography

/**
 * 字号阶梯。
 *
 * 用 Material 3 的默认值（`Typography()`），**不做任何覆盖**——
 * 面向老人"字要大"的需求，靠**设置里的三档缩放**实现，而不是改写字阶：
 *
 * - 档位定义在 `ui/settings/SettingsScreen.kt`（标准 1.0 / 大 1.15 / 特大 1.3）；
 * - 档位值存在 DataStore（`font_scale`）；
 * - 应用时在 `ui/navigation/SmaApp.kt` 用 `CompositionLocalProvider` 覆盖
 *   `LocalDensity` 的 **fontScale**（`Density(density, fontScale)`）。
 *
 * 为什么覆盖 `LocalDensity` 而不是逐个改 `Typography`：
 * `Typography` 里每个尺寸都是 **sp**，覆盖 fontScale 会让**所有** sp 一起缩放，
 * 不会漏掉某个样式；而逐个改 `Typography` 的话，加了新样式就忘了改，
 * 早晚出现"按钮里比正文还小"的怪事。
 *
 * 注意：缩放只作用于 **sp（文字）**，**dp（控件尺寸）不变**——
 * 所以按钮的 64dp 最小高度在任何档位下都是 64dp（见 `ui/components/BigButtons.kt`）。
 */
val SmaTypography = Typography()
