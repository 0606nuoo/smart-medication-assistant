package com.smartmedication.assistant.ui.reminder

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaOutlinedButton
import com.smartmedication.assistant.ui.components.SmaTonalButton
import com.smartmedication.assistant.ui.components.UiState

/**
 * 服药提醒页。
 *
 * 内容必须**可滚动**：小屏（320×568）上标题 + 药物清单 + 三个按钮会溢出，
 * 而「拍照核对」是本页唯一的核药入口，不能被挤出屏幕。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderScreen(
    viewModel: ReminderViewModel,
    planLocalId: Long,
    onBack: () -> Unit,
    onFinished: () -> Unit,
    onOpenVerify: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val planState by viewModel.plan.collectAsStateWithLifecycle()
    val action by viewModel.action.collectAsStateWithLifecycle()
    val snoozeMinutes by viewModel.snoozeMinutes.collectAsStateWithLifecycle()

    // 计划按本地 id 现读：提醒页可能从通知进入（只有 id），
    // 也可能从首页进入（数据可能已经变了）。本地库是事实来源。
    LaunchedEffect(planLocalId) {
        viewModel.load(planLocalId)
    }

    LaunchedEffect(action) {
        when (val current = action) {
            is ActionState.Done -> {
                // 立刻返回，别让提示条的四秒超时把老人按在原地。
                // 提示条由最外层的 Scaffold 承载，页面 pop 掉也还在。
                onNotify(current.message)
                viewModel.consumeAction()
                onFinished()
            }

            is ActionState.Failed -> {
                onNotify(current.message)
                viewModel.consumeAction()
            }

            else -> Unit
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("服药提醒") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        when (val current = planState) {
            is UiState.Loading -> LoadingView(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
            )

            is UiState.Error -> LoadErrorView(
                message = current.message,
                onRetry = { viewModel.retry() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )

            is UiState.Ready -> ReminderContent(  // 内容组合子见下
                plan = current.data,
                snoozeMinutes = snoozeMinutes,
                busy = action == ActionState.Working,
                onConfirm = viewModel::confirm,
                onSnooze = { viewModel.snooze() },
                onOpenVerify = onOpenVerify,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
internal fun ReminderContent(
    plan: LocalPlan,
    snoozeMinutes: Int,
    busy: Boolean,
    onConfirm: () -> Unit,
    onSnooze: () -> Unit,
    onOpenVerify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.FormPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(Dimens.SpaceLg))
        Text(
            text = "现在是 ${plan.title} ${plan.time}",
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text(
            text = "请准备本次的药物",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Dimens.SpaceLg))

        plan.medicines.forEach { medicine ->
            Text(
                text = "${medicine.name} × ${medicine.count}",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(vertical = Dimens.SpaceXs),
            )
        }

        Spacer(Modifier.height(Dimens.SpaceXl))

        SmaButton(
            onClick = onConfirm,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("已服用")
        }
        Spacer(Modifier.height(Dimens.SpaceMd))
        SmaOutlinedButton(
            onClick = onSnooze,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("${snoozeMinutes}分钟后提醒")
        }
        Spacer(Modifier.height(Dimens.SpaceMd))
        SmaTonalButton(
            onClick = onOpenVerify,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("拍照核对")
        }
        Spacer(Modifier.height(Dimens.SpaceLg))
    }
}
