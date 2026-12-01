package com.smartmedication.assistant.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.SmaDialogButton
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.ErrorExit
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaGroupCard
import com.smartmedication.assistant.ui.components.SmaGroupRow
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.theme.LocalSmaExtendedColors
import com.smartmedication.assistant.ui.theme.Dimens
import java.time.LocalDate

/**
 * 服药计划列表。
 *
 * 数据来自本地库，所以没有"加载中/加载失败"两态——本地永远有数据，
 * 空列表才显示「还没有服药计划」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanListScreen(
    viewModel: PlanListViewModel,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (Long) -> Unit,
    onNotify: (String) -> Unit,
) {
    val plansState by viewModel.plans.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    var pendingDelete by remember { mutableStateOf<LocalPlan?>(null) }

    // 提示条走**全局**那一个（挂在 SmaApp 的最外层 Scaffold 上）。
    // 原来这里自己挂了一个 SnackbarHost，同一条提示会因为所在路由不同
    // 而出现在不同地方——用户在计划页看到的和首页看到的不是一个位置。
    LaunchedEffect(message) {
        message?.let {
            onNotify(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("服药计划") },
                navigationIcon = { BackButton(onBack) },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreate) {
                Icon(Icons.Outlined.Add, contentDescription = "新建服药计划")
            }
        },
    ) { padding ->
        PlanListContent(
            state = plansState,
            onEdit = onEdit,
            onDelete = { pendingDelete = it },
            onRetry = viewModel::retry,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除服药计划") },
            text = { Text("确定删除「${target.title}」吗？已产生的服药记录会保留。") },
            confirmButton = {
                // 破坏性动作要用 error 色——同一行的删除图标就是红的，
                // 按钮却是默认色，不一致。
                // ⚠️ **确认键用 SmaDialogButton**（56dp）：M3 默认的 40dp
                // 老人点不准——而「删除」点不中还算好，**点歪了就麻烦了**。
                SmaDialogButton(
                    onClick = {
                        viewModel.delete(target.localId)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun PlanListContent(
    state: UiState<List<LocalPlan>>,
    onEdit: (Long) -> Unit,
    onDelete: (LocalPlan) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    when (val current = state) {
        is UiState.Loading -> {
            LoadingView(modifier.fillMaxSize())
            return
        }

        is UiState.Error -> {
            LoadErrorView(
                message = current.message,
                exit = ErrorExit.Retry(onRetry),
                modifier = modifier.fillMaxSize(),
            )
            return
        }

        is UiState.Ready -> PlanRows(
            plans = current.data,
            onEdit = onEdit,
            onDelete = onDelete,
            modifier = modifier,
        )
    }
}

@Composable
private fun PlanRows(
    plans: List<LocalPlan>,
    onEdit: (Long) -> Unit,
    onDelete: (LocalPlan) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (plans.isEmpty()) {
        Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("还没有服药计划", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text("点右下角的加号新建一个", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Dimens.ScreenPadding,
            end = Dimens.ScreenPadding,
            top = Dimens.ScreenPadding,
            bottom = 88.dp,
        ),
    ) {
        item {
            SmaGroupCard {
                plans.forEach { plan ->
                    SmaGroupRow(
                        title = plan.title,
                        subtitle = "${plan.time} · ${plan.repeat.describe()}",
                        icon = Icons.Outlined.Medication,
                        iconBackground = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        divider = false,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (plan.isEnded()) {
                                    PlanEndedLabel()
                                }
                                IconButton(onClick = { onEdit(plan.localId) }) {
                                    Icon(Icons.Outlined.Edit, contentDescription = "编辑")
                                }
                                IconButton(onClick = { onDelete(plan) }) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = "删除",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** 计划已结束：这是**计划状态**，不复用四种服药状态。 */
@Composable
private fun PlanEndedLabel() {
    val color = LocalSmaExtendedColors.current.warning
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Outlined.EventBusy,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(Dimens.SpaceXs))
        Text(
            text = "已结束",
            style = MaterialTheme.typography.bodyMedium,
            color = color,
        )
    }
}

/** 结束日期已过；结束日当天仍算有效。 */
private fun LocalPlan.isEnded(today: LocalDate = LocalDate.now()): Boolean {
    val endDate = planEndDate() ?: return false
    return endDate.isBefore(today)
}

private fun LocalPlan.planEndDate(): LocalDate? =
    repeat.endDate?.let { value ->
        runCatching { LocalDate.parse(value) }.getOrNull()
    }
