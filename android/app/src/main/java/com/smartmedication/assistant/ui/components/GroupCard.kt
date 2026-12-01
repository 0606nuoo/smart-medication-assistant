package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smartmedication.assistant.ui.theme.Dimens

/**
 * Pixel 风格的共享组件：分组卡片、分组行、图标片。
 *
 * 设置页与首页**共用**这一套——两个页面长得一样，才像同一个 App。
 */

/** 分组卡的圆角：28dp（Pixel 风格的大圆角卡片）。 */
private val GroupCardShape = RoundedCornerShape(28.dp)

/** 分组行的最小高度：72dp 的触控目标（老人点得中）。 */
val GroupRowMinHeight = 72.dp

/** 不可点的行变淡到多少（Material 的 disabled 透明度）。 */
private const val DISABLED_ALPHA = 0.38f

/** 分组行的测试标记：仪器测试要断言"行够高"，断言的是**行**不是行里的文字。 */
const val GroupRowTestTag = "sma-group-row"

/**
 * 白色圆角分组卡片。
 *
 * [header] 非空时在卡片顶部显示一个小标题（分组名）。
 */
@Composable
internal fun SmaGroupCard(
    modifier: Modifier = Modifier,
    header: String? = null,
    contentPadding: PaddingValues = PaddingValues(vertical = 4.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (header != null) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    start = Dimens.SpaceMd,
                    end = Dimens.SpaceMd,
                    bottom = Dimens.SpaceSm,
                ),
            )
        }
        Card(
            shape = GroupCardShape,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                content = content,
            )
        }
    }
}

/**
 * 分组里的一行：圆形图标片 + 标题 + 副标题 + 尾部内容。
 *
 * - 行高 ≥ [GroupRowMinHeight]（72dp）；
 * - `divider = true` 时在行下方画一条分隔线（**最后一行要传 false**）；
 * - 图标 `contentDescription = null`——行标题已经承载了语义，
 *   给老人念两遍没意义。
 */
@Composable
internal fun SmaGroupRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconBackground: Color = MaterialTheme.colorScheme.surfaceVariant,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    divider: Boolean = true,
    /** 测试标记：仪器测试要断言"行够高"时用它定位这一行。 */
    testTag: String? = null,
    onClick: (() -> Unit)? = null,
    /**
     * 这一行现在能不能点。
     *
     * 置 false 时：不可点 + **变淡**——老人要能看出"现在按不动"，
     * 而不是以为按了没反应。
     */
    enabled: Boolean = true,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = GroupRowMinHeight)
                .alpha(if (enabled) 1f else DISABLED_ALPHA)
                .then(
                    if (testTag != null) {
                        Modifier.testTag(testTag)
                    } else {
                        Modifier.testTag(GroupRowTestTag)
                    },
                )
                .then(
                    if (onClick != null && enabled) {
                        Modifier.clickable(onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            if (icon != null) {
                SmaIconChip(icon = icon, background = iconBackground, tint = iconTint)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            trailing?.invoke(this)
        }
        if (divider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = Dimens.SpaceMd),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/**
 * 圆形彩色图标片：40dp 圆底 + 22dp 图标。
 *
 * 这是"系统设置页"最有辨识度的一笔：每个条目前面一个彩色小圆。
 */
@Composable
internal fun SmaIconChip(
    icon: ImageVector,
    background: Color,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** 右侧的「›」。 */
@Composable
internal fun SmaChevron(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(24.dp),
    )
}

/** 右侧的值文字（字号、时长、版本号）。 */
@Composable
internal fun SmaValueText(value: String, modifier: Modifier = Modifier) {
    Text(
        text = value,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
