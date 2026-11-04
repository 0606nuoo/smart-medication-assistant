package com.smartmedication.assistant.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.Plan
import com.smartmedication.assistant.domain.model.TodayPlan
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaTonalButton
import com.smartmedication.assistant.ui.components.StatusLabel
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.theme.Dimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenReminder: (Plan) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()

    // 回到前台时静默刷新：计划可能刚在别处被改过，
    // 用户看到旧数据会以为没保存成功。
    LifecycleResumeEffect(Unit) {
        viewModel.reloadSilently()
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("智能服药助手") }) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            HomeContent(
                state = state,
                onRetry = { viewModel.load() },
                onOpenReminder = onOpenReminder,
            )
        }
    }
}

/**
 * 首页的三态内容。
 *
 * 抽出来是为了能在仪器测试里直接喂各种状态——
 * 三态语义（加载中 > 失败 > 内容）是最容易回归的设计决定。
 */
@Composable
internal fun HomeContent(
    state: UiState<TodayPlan>,
    onRetry: () -> Unit,
    onOpenReminder: (Plan) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val current = state) {
        is UiState.Loading -> LoadingView(modifier.fillMaxSize())

        is UiState.Error -> LoadErrorView(
            message = current.message,
            onRetry = onRetry,
            modifier = modifier.fillMaxSize(),
        )

        is UiState.Ready -> TodayContent(
            today = current.data,
            onOpenReminder = onOpenReminder,
            modifier = modifier,
        )
    }
}

@Composable
private fun TodayContent(
    today: TodayPlan,
    onOpenReminder: (Plan) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        item {
            Text(today.date, style = MaterialTheme.typography.titleMedium)
        }
        item {
            Spacer(Modifier.height(Dimens.SpaceMd))
            NextPlanCard(next = today.nextPlan, onOpenReminder = onOpenReminder)
        }
        item {
            Spacer(Modifier.height(Dimens.SpaceLg))
            Text("今日服药状态", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Dimens.SpaceSm))
        }
        if (today.entries.isEmpty()) {
            item {
                Text("今日暂无计划", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            items(today.entries, key = { it.planId }) { entry ->
                ListItem(
                    leadingContent = {
                        Icon(Icons.Outlined.Medication, contentDescription = null)
                    },
                    headlineContent = {
                        Text(entry.time, style = MaterialTheme.typography.titleMedium)
                    },
                    trailingContent = {
                        StatusLabel(entry.status)
                    },
                )
                HorizontalDivider()
            }
        }
    }
}

/**
 * 下一次服药卡片。
 *
 * `next == null` 只有一种含义：**后端说今天确实没有下一次服药**。
 * 「还没取到」由外层的三态处理，绝不会走到这里。
 */
@Composable
private fun NextPlanCard(
    next: Plan?,
    onOpenReminder: (Plan) -> Unit,
) {
    if (next == null) {
        Card {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.FormPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "今日无服药计划",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.FormPadding),
        ) {
            Text("下一次服药", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Dimens.SpaceSm))
            // 时间不合法时不能留白——空白看着像"没加载出来"，
            // 其实是这个计划的时间有问题（后端不校验 time，客户端表单会拦）。
            // 说清楚比留白强。
            if (TimeFormat.isValid(next.time)) {
                Text(next.time, style = MaterialTheme.typography.displaySmall)
            } else {
                Text(
                    "时间未设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(Dimens.SpaceMd))
            next.medicines.forEach { medicine ->
                Text(
                    "${medicine.name} × ${medicine.count}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(vertical = Dimens.SpaceXs),
                )
            }
            Spacer(Modifier.height(Dimens.SpaceMd))
            SmaTonalButton(onClick = { onOpenReminder(next) }) {
                Icon(Icons.Outlined.NotificationsActive, contentDescription = null)
                Spacer(Modifier.width(Dimens.SpaceSm))
                Text("查看提醒")
            }
        }
    }
}
