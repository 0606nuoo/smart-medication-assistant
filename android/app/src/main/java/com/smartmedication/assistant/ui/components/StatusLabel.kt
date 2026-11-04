package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.ui.theme.LocalSmaExtendedColors
import com.smartmedication.assistant.ui.theme.SmaExtendedColors

/**
 * 服药状态的呈现：**图标 + 颜色 + 文字**。
 *
 * 为什么要图标和颜色：状态是老人每天要看的东西，`docs/page_design.md`
 * 明确要求「重要状态要明显」。原来四种状态全是同样的黑字，
 * 扫一眼分不出"吃完了没有"。
 *
 * 文字**永远保留**——颜色和图标是辅助，不是替代。
 * 老人分不清红绿时，文字还能兜底。
 *
 * 映射放在 UI 层（这里），不在 `domain/DoseStatus` 里：
 * 领域枚举是纯 Kotlin，不能引 Android/Compose 依赖。
 */
@Composable
internal fun StatusLabel(
    status: DoseStatus,
    modifier: Modifier = Modifier,
) {
    val extended = LocalSmaExtendedColors.current
    val color = status.tint(extended)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = status.icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = status.label,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
        )
    }
}

/**
 * 状态图标。
 *
 * `pending` 与 `unconfirmed` **共用同一个图标**：状态契约里两者都显示「待完成」，
 * 界面上必须长得一样——同样文字配两个不同图标反而更让人困惑。
 */
private val DoseStatus.icon: ImageVector
    get() = when (this) {
        DoseStatus.COMPLETED -> Icons.Filled.CheckCircle
        DoseStatus.DELAYED -> Icons.Outlined.Schedule
        DoseStatus.PENDING, DoseStatus.UNCONFIRMED -> Icons.Outlined.RadioButtonUnchecked
    }

/**
 * 状态文字/图标的颜色。
 *
 * 「已完成」「延迟完成」用扩展色（绿 / 琥珀）；
 * 「待完成」用色板自带的 `onSurfaceVariant`——**不硬编码**灰色。
 */
@Composable
private fun DoseStatus.tint(extended: SmaExtendedColors): Color =
    when (this) {
        DoseStatus.COMPLETED -> extended.success
        DoseStatus.DELAYED -> extended.warning
        DoseStatus.PENDING, DoseStatus.UNCONFIRMED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
