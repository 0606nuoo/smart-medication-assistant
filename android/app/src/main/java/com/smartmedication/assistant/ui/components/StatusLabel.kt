package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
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
 *
 * 映射本身抽成了**纯函数**（[tintRole] / [statusTint] / [iconVector]），
 * 不是 composable 里的私有属性——这样 JVM 单测能直接断言
 * 「待确认用的是警告色」「三种状态的图标两两不同」
 * （见 `ui/components/StatusVisualsTest.kt`）。
 */
@Composable
internal fun StatusLabel(
    status: DoseStatus,
    modifier: Modifier = Modifier,
) {
    val extended = LocalSmaExtendedColors.current
    val color = statusTint(
        role = status.tintRole(),
        extended = extended,
        neutral = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = status.iconVector(),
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
 * 状态的颜色**角色**（扩展色里的哪个槽位）。
 *
 * 抽成枚举而不是直接给颜色，是为了能**在 JVM 单测里断言**：
 * 「待确认」用的是警告色（琥珀），不是中性色。
 */
internal enum class StatusTintRole {
    /** 绿（扩展色 `success`）。 */
    Success,

    /** 琥珀（扩展色 `warning`）。 */
    Warning,

    /** 中性（色板自带的 `onSurfaceVariant`）。 */
    Neutral,
}

/**
 * 状态 → 颜色角色（纯函数）。
 *
 * - 已完成 → 成功（绿）
 * - 延迟完成 / **待确认** → 警告（琥珀）
 * - 待完成 → 中性（色板自带）
 *
 * 「待确认」用琥珀而不是红：这个 App 里红是"操作出错 / 破坏性"
 * （删除按钮、加载失败页），用在状态上会让老人以为 App 坏了。
 * 琥珀的对比度已经由 `StatusContrastTest` 钉住（浅/深底各 ≥ 4.5:1）。
 */
internal fun DoseStatus.tintRole(): StatusTintRole = when (this) {
    DoseStatus.COMPLETED -> StatusTintRole.Success
    DoseStatus.DELAYED, DoseStatus.UNCONFIRMED -> StatusTintRole.Warning
    DoseStatus.PENDING -> StatusTintRole.Neutral
}

/**
 * 颜色角色 → 具体颜色（纯函数）。
 *
 * @param neutral 中性色（色板自带 `onSurfaceVariant`），由调用方在 composable 里取。
 */
internal fun statusTint(
    role: StatusTintRole,
    extended: SmaExtendedColors,
    neutral: Color,
): Color = when (role) {
    StatusTintRole.Success -> extended.success
    StatusTintRole.Warning -> extended.warning
    StatusTintRole.Neutral -> neutral
}

/**
 * 状态 → 图标（纯函数，不是 composable）。
 *
 * 「待完成」「待确认」「延迟完成」三个图标**必须两两不同**：
 * 老人靠图标扫一眼就知道"还没吃 / 吃了但没确认 / 晚点才吃"，
 * 三个长得一样等于没画图标。
 *
 * 「待确认」**不再与「待完成」共用图标**：它是漏服
 * （过了计划时刻 + 宽限期还没确认），必须一眼看得出"这一顿不对劲"，
 * 不能跟"还没到点"长得一样。
 *
 * - 已完成 → 实心对勾
 * - 延迟完成 → 时钟
 * - 待确认 → 感叹号（漏服：过了点还没确认）
 * - 待完成 → 空心圆
 */
internal fun DoseStatus.iconVector(): ImageVector = when (this) {
    DoseStatus.COMPLETED -> Icons.Filled.CheckCircle
    DoseStatus.DELAYED -> Icons.Outlined.Schedule
    DoseStatus.UNCONFIRMED -> Icons.Outlined.ErrorOutline
    DoseStatus.PENDING -> Icons.Outlined.RadioButtonUnchecked
}
