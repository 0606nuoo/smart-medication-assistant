package com.smartmedication.assistant.ui.theme

/**
 * 状态色的**原始 ARGB 值**。
 *
 * 单独抽成一个纯 Kotlin 对象（不引 Compose），是为了让对比度守卫测试
 * 能直接拿这些整数算 WCAG 比值——Compose 的 `Color` 在 JVM 单测里不好使。
 *
 * 取值标准：作为**正文颜色**压在 M3 基线的 surface 上时，
 * 对比度必须 ≥ 4.5:1（WCAG AA 正文标准）。这个下限由
 * `StatusContrastTest` 钉住（浅色底、深色底各测一遍），别随手改。
 *
 * 为什么需要自定义：M3 基线色板**没有** success / warning 角色——
 * 基线紫的 `primary` 是紫、`tertiary` 是粉褐，都不适合表示"已完成"和"延迟完成"。
 * 而服药状态是老人每天要看的东西，必须一眼分清。
 */
object StatusPalette {

    /** 「已完成」的绿——浅色底上用。 */
    const val SUCCESS_LIGHT: Int = 0xFF2E6A34.toInt()

    /** 「已完成」的绿——深色底上用。 */
    const val SUCCESS_DARK: Int = 0xFF7ADF83.toInt()

    /** 「延迟完成」的琥珀——浅色底上用。 */
    const val WARNING_LIGHT: Int = 0xFF8A5100.toInt()

    /** 「延迟完成」的琥珀——深色底上用。 */
    const val WARNING_DARK: Int = 0xFFFFB95C.toInt()
}
