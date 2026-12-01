package com.smartmedication.assistant.ui.reminder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.ErrorExit
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaOutlinedButton
import com.smartmedication.assistant.ui.components.StatusLabel
import com.smartmedication.assistant.ui.components.UiState
import java.time.LocalDate

/**
 * 服药提醒页。
 *
 * **只有两个操作**：
 * - 「已服用」——记录这次服用。**有网**就进拍照核对页（核对通过才算服了），
 *   **断网**就直接确认并提示「未拍照核对」（别把老人卡在吃不了药上）；
 * - 「N分钟后提醒」。
 *
 * 内容必须**可滚动**：小屏（320×568）上标题 + 药物清单 + 按钮会溢出。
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
    val status by viewModel.status.collectAsStateWithLifecycle()

    // 计划按本地 id 现读：提醒页可能从通知进入（只有 id），
    // 也可能从首页进入（数据可能已经变了）。本地库是事实来源。
    LaunchedEffect(planLocalId) {
        viewModel.load(planLocalId)
    }

    // 回到前台时重新读一次：核对页完成后退回这里，这一顿已经「已完成」了，
    // 不刷新的话还挂着「待完成」——那是**假终态**，比慢一拍严重得多。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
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

            // 有网：这一步该去拍照核对页了。
            // 「已服用」是给老人看的说法，核对是背后的那道闸——
            // 不用让他先理解"拍照核对"这套词才敢点。
            ActionState.OpenVerify -> {
                viewModel.consumeAction()
                onOpenVerify()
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
                // 「找不到这条服药计划」重试多少次都没用——
                // 那时给一颗永远失败的重试按钮，老人点了会以为 App 坏了。
                // 改成一颗「返回」。
                // ⚠️ 出路**必须二选一**：既不能重试又没有按钮 = 死胡同。
                exit = if (current.retryable) {
                    ErrorExit.Retry { viewModel.retry() }
                } else {
                    ErrorExit.Back { onBack() }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )

            is UiState.Ready -> ReminderContent(  // 内容组合子见下
                plan = current.data,
                status = status,
                snoozeMinutes = snoozeMinutes,
                // ⚠️ **在忙时把「在做什么」传给界面**：判网是阻塞的（最坏 1.5 秒），
                // 老人点了「已服用」之后如果界面毫无变化，会以为**没点着**。
                busyMessage = (action as? ActionState.Working)?.message,
                onSnooze = { viewModel.snooze() },
                onTakeDose = { viewModel.takeDose() },
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
internal fun ReminderContent(
    plan: LocalPlan,
    status: DoseStatus,
    snoozeMinutes: Int,
    /**
     * 在忙时给老人看的说明；null = 不忙。
     *
     * ⚠️ **不是 Boolean**：光知道「在忙」不够——
     * 老人不知道是在检查网络还是在记服药。得说清**在做什么**。
     */
    busyMessage: String?,
    onSnooze: () -> Unit,
    onTakeDose: () -> Unit,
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

        // 今天不是服药日时明确说清楚，但**不禁用**核对入口：
        // 老人可能真要补吃一顿，系统不该替他做决定。
        if (!plan.repeat.dosesOn(LocalDate.now())) {
            Spacer(Modifier.height(Dimens.SpaceMd))
            Text(
                text = "今天不是这个计划的服药日",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        // 已经吃过了就别再让人点「已服用」——那是在骗老人。
        if (status.isCompleted) {
            Spacer(Modifier.height(Dimens.SpaceLg))
            StatusLabel(status)
            Spacer(Modifier.height(Dimens.SpaceSm))
            Text(
                text = "本次已经记录过了",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            return@Column
        }

        Spacer(Modifier.height(Dimens.SpaceXl))

        // ⚠️ **在忙时把说明显示出来**：判网是阻塞的（最坏 1.5 秒），
        // 老人点了「已服用」之后如果只有一颗变灰的按钮，会以为**没点着**——
        // 于是连点，或者干脆去找别的地方。
        //
        // 说明就放在按钮**上面**：按钮里的文案会被截断，
        // 而一句完整的「正在检查是否连得上服务器…」放在外面才读得完。
        if (busyMessage != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.SpaceSm),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(Dimens.SpaceSm))
                Text(
                    text = busyMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // **主动作只有一个**：老人只认「已服用」这一个说法。
        // 有网还是断网由 ViewModel 判：有网进拍照核对页，断网直接确认。
        SmaButton(
            onClick = onTakeDose,
            enabled = busyMessage == null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("已服用")
        }
        Spacer(Modifier.height(Dimens.SpaceMd))
        SmaOutlinedButton(
            onClick = onSnooze,
            enabled = busyMessage == null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("${snoozeMinutes}分钟后提醒")
        }
        Spacer(Modifier.height(Dimens.SpaceLg))
    }
}
