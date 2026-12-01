package com.smartmedication.assistant.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.ui.components.ErrorExit
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaGroupCard
import com.smartmedication.assistant.ui.components.SmaGroupRow
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.components.StatusLabel
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.theme.LocalSmaExtendedColors

/**
 * 服药记录：**底部弹层**，不是一页。
 *
 * 入口是首页里独立一组的「服药记录」行。数据来自本地库——断网也能看历史。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsSheet(
    viewModel: RecordsViewModel,
    onDismiss: () -> Unit,
    onSyncNow: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        RecordsSheetContent(
            state = state,
            onSyncNow = onSyncNow,
            onRetry = viewModel::retry,
            // 空态那颗「回到今天的计划」：关掉弹层，首页的今日列表就在下面。
            onGoToToday = onDismiss,
        )
    }
}

/**
 * 弹层内容。
 *
 * 抽出来是为了能在仪器测试里直接喂数据。
 */
@Composable
internal fun RecordsSheetContent(
    state: UiState<List<RecordsGroup>>,
    modifier: Modifier = Modifier,
    onSyncNow: () -> Unit = {},
    onRetry: () -> Unit = {},
    /** 空态那颗「回到今天的计划」：关掉弹层，首页的今日列表就在下面。 */
    onGoToToday: () -> Unit = {},
) {
    when (val current = state) {
        // 本地库还没读出来的时候**不能**显示「暂无记录」——
        // 「没取到」不等于「确实没有」。
        is UiState.Loading -> LoadingView(modifier.fillMaxWidth())

        is UiState.Error -> LoadErrorView(
            message = current.message,
            exit = ErrorExit.Retry(onRetry),
            modifier = modifier.fillMaxWidth(),
        )

        is UiState.Ready -> RecordList(current.data, modifier, onSyncNow, onGoToToday)
    }
}

@Composable
private fun RecordList(
    groups: List<RecordsGroup>,
    modifier: Modifier = Modifier,
    onSyncNow: () -> Unit = {},
    onGoToToday: () -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // 标题：弹层也要说清楚自己是什么，老人不会凭空知道滑出来的是什么。
        Text(
            text = "服药记录",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(
                start = Dimens.ScreenPadding,
                end = Dimens.ScreenPadding,
                top = Dimens.SpaceMd,
                bottom = Dimens.SpaceSm,
            ),
        )

        if (groups.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.FormPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "暂无记录",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(Dimens.SpaceSm))
                // ⚠️ **空态不能只有一句「暂无记录」**：
                // 老人会以为"这个功能坏了"。说清记录是怎么来的，
                // 再给一个**现在能做什么**的出口。
                Text(
                    recordsEmptySubtitle(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Dimens.SpaceMd))
                SmaButton(onClick = onGoToToday) {
                    Text(recordsEmptyAction())
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = Dimens.ScreenPadding,
                    end = Dimens.ScreenPadding,
                    bottom = Dimens.FormPadding,
                ),
            ) {
                items(groups, key = { it.date }) { group ->
                    Text(
                        text = group.date,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(
                            top = Dimens.SpaceMd,
                            bottom = Dimens.SpaceSm,
                        ),
                    )
                    SmaGroupCard {
                        group.records.forEachIndexed { index, record ->
                            SmaGroupRow(
                                title = record.title ?: "(已删除计划)",
                                subtitle = record.time,
                                icon = Icons.Outlined.Medication,
                                iconBackground = MaterialTheme.colorScheme.primaryContainer,
                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                divider = index != group.records.lastIndex,
                                trailing = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
                                    ) {
                                        // 「未核对」只对**已确认**的记录显示：
                                        // pending 是「还没吃」，不是「漏核对」。
                                        if (!record.verified && record.status.isCompleted) {
                                            UnverifiedLabel()
                                        }
                                        StatusLabel(record.status)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // 把还没推给后端的记录推上去。**按钮要够大**（64dp）——
        // 这是老人唯一的"现在就把记录传上去"的出口。
        SmaTextButton(
            onClick = onSyncNow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.ScreenPadding),
        ) {
            Text("立即同步")
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/**
 * 「未核对」标记：这一顿**没有照片佐证**（走了例外入口，或老版本记的）。
 *
 * 用 warning 色（[LocalSmaExtendedColors]）——**不硬编码颜色**，
 * 对比度由 `StatusContrastTest` 钉住。
 */
@Composable
private fun UnverifiedLabel(modifier: Modifier = Modifier) {
    val extended = LocalSmaExtendedColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Warning,
            contentDescription = null,
            tint = extended.warning,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = "未核对",
            style = MaterialTheme.typography.bodyMedium,
            color = extended.warning,
        )
    }
}
