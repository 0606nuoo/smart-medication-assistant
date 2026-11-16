package com.smartmedication.assistant.ui.theme

/**
 * Pixel 风格的色板。
 *
 * **原始值是纯 Kotlin 的 Int**（不引 Compose，好让 JVM 单测直接算对比度）——
 * 与 [StatusPalette] 同一套路。
 *
 * 页面底色是浅灰、卡片是白、强调色是 Pixel 蓝：这是"系统设置页"的观感，
 * 也是给老人最熟悉的一套视觉语言。
 */
object PixelPalette {

    // ---------- 浅色 ----------

    /** 页面底色：浅灰。 */
    const val BACKGROUND_LIGHT = 0xFFF1F3F4.toInt()

    /** 卡片底色：白。 */
    const val SURFACE_LIGHT = 0xFFFFFFFF.toInt()

    /** 主色：Pixel 蓝。 */
    const val PRIMARY_LIGHT = 0xFF1A73E8.toInt()

    /** 主色上的文字（实心按钮）。 */
    const val ON_PRIMARY_LIGHT = 0xFFFFFFFF.toInt()

    /** 标题文字。 */
    const val ON_SURFACE_LIGHT = 0xFF1F1F1F.toInt()

    /** 副标题文字。 */
    const val ON_SURFACE_VARIANT_LIGHT = 0xFF5F6368.toInt()

    /** 分隔线。 */
    const val DIVIDER_LIGHT = 0xFFE0E0E0.toInt()

    /** 淡色填充（tonal 按钮、选中态）。 */
    const val PRIMARY_CONTAINER_LIGHT = 0xFFE8F0FE.toInt()

    /** 淡色填充上的文字。 */
    const val ON_PRIMARY_CONTAINER_LIGHT = 0xFF174EA6.toInt()

    /** 错误色（时间未设置、删除）。 */
    const val ERROR_LIGHT = 0xFFB3261E.toInt()

    // ---------- 深色 ----------

    /** 页面底色。 */
    const val BACKGROUND_DARK = 0xFF202124.toInt()

    /** 卡片底色。 */
    const val SURFACE_DARK = 0xFF2D2F31.toInt()

    /** 主色（深色下要提亮才看得清）。 */
    const val PRIMARY_DARK = 0xFF8AB4F8.toInt()

    /** 主色上的文字。 */
    const val ON_PRIMARY_DARK = 0xFF062E6F.toInt()

    /** 标题文字。 */
    const val ON_SURFACE_DARK = 0xFFE3E3E3.toInt()

    /** 副标题文字。 */
    const val ON_SURFACE_VARIANT_DARK = 0xFF9AA0A6.toInt()

    /** 分隔线。 */
    const val DIVIDER_DARK = 0xFF3C4043.toInt()

    /** 淡色填充。 */
    const val PRIMARY_CONTAINER_DARK = 0xFF174EA6.toInt()

    /** 淡色填充上的文字。 */
    const val ON_PRIMARY_CONTAINER_DARK = 0xFFA8C7FA.toInt()

    /** 错误色。 */
    const val ERROR_DARK = 0xFFF2B8B5.toInt()
}
