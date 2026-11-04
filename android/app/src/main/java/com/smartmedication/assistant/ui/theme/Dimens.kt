package com.smartmedication.assistant.ui.theme

import androidx.compose.ui.unit.dp

/**
 * 间距刻度。
 *
 * 原来每处自己写 dp，用出来的值有 4 / 8 / 12 / 16 / 24 / 48 / 88 / 96 一堆，
 * 12dp 只在两个奇怪的地方出现过（"加载失败"标题与原因之间、两个按钮之间），
 * 88dp 和 96dp 更是为了躲开某个元素临时凑的数。
 *
 * 收敛成一条 4 / 8 / 16 / 24 / 32 的刻度，间距才有节奏。
 * 屏幕边距分两类：列表类 16dp、表单类 24dp。
 */
object Dimens {
    /** 元素内部的最小间距（比如图标与文字之间）。 */
    val SpaceXs = 4.dp

    /** 紧密相关的元素之间（比如标题与它的副标题）。 */
    val SpaceSm = 8.dp

    /** 同一组内的元素之间（比如两个按钮之间）。 */
    val SpaceMd = 16.dp

    /** 不同组之间（比如一段内容与下一段）。 */
    val SpaceLg = 24.dp

    /** 页面级的大块留白。 */
    val SpaceXl = 32.dp

    /** 列表类页面的屏幕边距。 */
    val ScreenPadding = 16.dp

    /** 表单类页面的屏幕边距（输入框更多，需要更多呼吸空间）。 */
    val FormPadding = 24.dp
}
