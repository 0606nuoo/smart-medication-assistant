package com.smartmedication.assistant.ui.theme

import androidx.compose.material3.Typography

/**
 * 字号阶梯。
 *
 * Phase 0 先用 Material 3 默认值。面向老年用户的大字号方案
 * （`docs/page_design.md` 的「大字体、大按钮、少层级」要求）在 Phase 5 视觉定稿时确定，
 * 届时**显式写死**每一档字号，不做运行时缩放。
 */
val SmaTypography = Typography()
