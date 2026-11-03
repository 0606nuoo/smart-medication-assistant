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
import androidx.compose.material.icons.filled.Medication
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
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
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
            when (val current = state) {
                is UiState.Loading -> LoadingView(Modifier.fillMaxSize())

                is UiState.Error -> LoadErrorView(
                    message = current.message,
                    onRetry = { viewModel.load() },
                    modifier = Modifier.fillMaxSize(),
                )

                is UiState.Ready -> RecordsContent(current.data)
            }
        }
    }
}

@Composable
private fun RecordsContent(groups: List<RecordsGroup>) {
    if (groups.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("暂无记录", style = MaterialTheme.typography.titleMedium)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        items(groups, key = { it.date }) { group ->
            Column {
                Text(group.date, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                group.records.forEach { record ->
                    ListItem(
                        leadingContent = {
                            Icon(Icons.Filled.Medication, contentDescription = null)
                        },
                        headlineContent = {
                            // 计划被删掉时，名称快照可能取不回来。
                            Text(record.title ?: "(已删除计划)")
                        },
                        supportingContent = {
                            Text(record.time)
                        },
                        trailingContent = {
                            Text(record.status.label, style = MaterialTheme.typography.bodyMedium)
                        },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}
