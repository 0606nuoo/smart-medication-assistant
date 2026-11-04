package com.smartmedication.assistant.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.StatusLabel
import com.smartmedication.assistant.ui.components.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsScreen(viewModel: RecordsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()

    // 回到前台时静默刷新：计划可能刚在别处被改过，
    // 用户看到旧数据会以为没保存成功。
    LifecycleResumeEffect(Unit) {
        viewModel.reloadSilently()
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("服药记录") }) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            RecordsContent(
                state = state,
                onRetry = { viewModel.load() },
            )
        }
    }
}

/**
 * 记录页的三态内容。抽出来是为了能在仪器测试里直接喂各种状态。
 */
@Composable
internal fun RecordsContent(
    state: UiState<List<RecordsGroup>>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val current = state) {
        is UiState.Loading -> LoadingView(modifier.fillMaxSize())

        is UiState.Error -> LoadErrorView(
            message = current.message,
            onRetry = onRetry,
            modifier = modifier.fillMaxSize(),
        )

        is UiState.Ready -> RecordList(current.data, modifier)
    }
}

/**
 * 把同一天同一时刻的多条记录折叠成一条。
 *
 * snooze 之后再 confirm，后端会留下**两条**同日记录（一条 pending、一条 completed，
 * 见 `backend/tests/test_api.py` 的 snooze→confirm 用例）。原样显示就是
 * "08:00 待完成"和"08:00 已完成"两行，老人会以为要吃两次。
 * 折叠后取状态最好的那条。
 */
private fun List<DoseRecord>.foldByTime(): List<DoseRecord> =
    groupBy { it.time }
        .map { (_, records) -> records.maxBy { it.status.displayPriority } }
        .sortedBy { it.time }

/** 同一条记录有多条时，哪条的状态最"好"（最该展示给用户）。 */
private val DoseStatus.displayPriority: Int
    get() = when (this) {
        DoseStatus.COMPLETED -> 3
        DoseStatus.DELAYED -> 2
        DoseStatus.PENDING -> 1
        DoseStatus.UNCONFIRMED -> 0
    }

@Composable
private fun RecordList(
    groups: List<RecordsGroup>,
    modifier: Modifier = Modifier,
) {
    if (groups.isEmpty()) {
        Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("暂无记录", style = MaterialTheme.typography.titleMedium)
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenPadding),
    ) {
        items(groups, key = { it.date }) { group ->
            Column {
                Text(group.date, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Dimens.SpaceSm))
                group.records.foldByTime().forEach { record ->
                    ListItem(
                        leadingContent = {
                            Icon(Icons.Outlined.Medication, contentDescription = null)
                        },
                        headlineContent = {
                            // 计划被删掉时，名称快照可能取不回来。
                            Text(record.title ?: "(已删除计划)")
                        },
                        supportingContent = {
                            Text(record.time)
                        },
                        trailingContent = {
                            StatusLabel(record.status)
                        },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}
