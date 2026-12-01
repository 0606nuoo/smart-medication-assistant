package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import com.smartmedication.assistant.ui.theme.IconPalette

/**
 * 设置行：图标片配色直接来自 [IconPalette]，不用每处挑颜色。
 *
 * 深浅两套配色由 [IconPalette] 的 `*_LIGHT` / `*_DARK` 给，
 * 这里按当前配色是不是深色挑一套（不另外读系统设置——主题由 App 决定，
 * 跟着 `MaterialTheme` 走才不会和实际配色对不上）。
 */
@Composable
internal fun SmaSettingsRow(
    title: String,
    icon: ImageVector,
    palette: IconPalette.Entry,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    /** 这一行现在能不能点（置 false 会变淡且不可点）。 */
    enabled: Boolean = true,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val entry = palette.forDark(isDark)
    SmaGroupRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconBackground = Color(entry.background),
        iconTint = Color(entry.tint),
        divider = divider,
        onClick = onClick,
        enabled = enabled,
        trailing = trailing,
        modifier = modifier,
    )
}

/** 这一组配色在深色主题下的对应版本。 */
private fun IconPalette.Entry.forDark(isDark: Boolean): IconPalette.Entry {
    if (!isDark) return this
    return when (this) {
        IconPalette.PLAN_LIGHT -> IconPalette.PLAN_DARK
        IconPalette.REMINDER_LIGHT -> IconPalette.REMINDER_DARK
        IconPalette.NOTIFICATION_LIGHT -> IconPalette.NOTIFICATION_DARK
        IconPalette.ALARM_LIGHT -> IconPalette.ALARM_DARK
        IconPalette.SNOOZE_LIGHT -> IconPalette.SNOOZE_DARK
        IconPalette.TEXT_LIGHT -> IconPalette.TEXT_DARK
        IconPalette.HISTORY_LIGHT -> IconPalette.HISTORY_DARK
        else -> IconPalette.NEUTRAL_DARK
    }
}
