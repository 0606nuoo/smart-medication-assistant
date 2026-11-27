package com.smartmedication.assistant.ui.components

import androidx.compose.ui.graphics.Color
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.ui.theme.DarkExtendedColors
import com.smartmedication.assistant.ui.theme.LightExtendedColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 状态 → 图标 / 颜色的映射。
 *
 * 这条映射以前是 composable 里的私有属性，JVM 单测测不了——
 * 于是"三个状态长得一模一样"这种事没人拦得住。
 * 现在抽成了纯函数（`tintRole` / `statusTint` / `iconVector`），这里钉住两条：
 *
 * 1. **待确认用的是警告色（琥珀）**，不是中性色，更不是红——
 *    这个 App 里红是"操作出错 / 破坏性"，用在状态上会让老人以为 App 坏了；
 * 2. **待完成 / 待确认 / 延迟完成的图标两两不同**——
 *    老人靠图标扫一眼就知道"还没吃 / 过了点还没确认 / 晚点才吃"。
 */
class StatusVisualsTest {

    @Test
    fun `待确认用的是警告色 不是中性色`() {
        val role = DoseStatus.UNCONFIRMED.tintRole()

        assertEquals(StatusTintRole.Warning, role)
        // 具体颜色就是扩展色里的琥珀。
        assertEquals(LightExtendedColors.warning, statusTint(role, LightExtendedColors, NEUTRAL))
        assertEquals(DarkExtendedColors.warning, statusTint(role, DarkExtendedColors, NEUTRAL))
        // 不能是中性色（那跟"待完成"长得一样）。
        assertNotEquals(NEUTRAL, statusTint(role, LightExtendedColors, NEUTRAL))
    }

    @Test
    fun `延迟完成也用警告色`() {
        assertEquals(StatusTintRole.Warning, DoseStatus.DELAYED.tintRole())
    }

    @Test
    fun `已完成用成功色 待完成用中性色`() {
        assertEquals(StatusTintRole.Success, DoseStatus.COMPLETED.tintRole())
        assertEquals(StatusTintRole.Neutral, DoseStatus.PENDING.tintRole())
    }

    @Test
    fun `待确认的图标与待完成不同`() {
        assertNotEquals(
            "「待确认」和「待完成」不能共用图标",
            DoseStatus.PENDING.iconVector(),
            DoseStatus.UNCONFIRMED.iconVector(),
        )
    }

    @Test
    fun `待确认 延迟完成 待完成的图标两两不同`() {
        val pending = DoseStatus.PENDING.iconVector()
        val unconfirmed = DoseStatus.UNCONFIRMED.iconVector()
        val delayed = DoseStatus.DELAYED.iconVector()

        assertNotEquals("「待完成」与「待确认」", pending, unconfirmed)
        assertNotEquals("「待确认」与「延迟完成」", unconfirmed, delayed)
        assertNotEquals("「待完成」与「延迟完成」", pending, delayed)
    }

    @Test
    fun `已完成的图标与其它状态都不同`() {
        val completed = DoseStatus.COMPLETED.iconVector()

        assertNotEquals(completed, DoseStatus.PENDING.iconVector())
        assertNotEquals(completed, DoseStatus.UNCONFIRMED.iconVector())
        assertNotEquals(completed, DoseStatus.DELAYED.iconVector())
    }

    companion object {
        /** 假的中性色：断言的是"没用中性色"，不关心它长什么样。 */
        private val NEUTRAL = Color(0xFF5F6368)
    }
}
