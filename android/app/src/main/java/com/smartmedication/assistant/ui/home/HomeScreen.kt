package com.smartmedication.assistant.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.data.sync.SyncStatus
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaChevron
import com.smartmedication.assistant.ui.components.SmaGroupCard
import com.smartmedication.assistant.ui.components.SmaGroupRow
import com.smartmedication.assistant.ui.components.SmaSettingsRow
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.components.SmaTonalButton
import com.smartmedication.assistant.ui.components.StatusLabel
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.records.RecordsSheet
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.theme.IconPalette
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * 首页三张分组卡的测试标记。
 *
 * 仪器测试要断言的是「**服药记录自己占一组**」——
 * 只比三个文字的纵坐标是不够的：把「服药记录」并进「服药计划 / 设置」那张卡、
 * 但保持上下顺序，那样的断言照样会过。卡上的标记才能证明它**落在哪张卡里**。
 */
internal object HomeGroupTags {
    /** 「今日服药计划」那张卡（含它的小标题）。 */
    const val TODAY = "home-group-today"

    /** 「服药记录」那张卡（无标题，就一行）。 */
    const val RECORDS = "home-group-records"

    /** 「服药计划 / 设置」那张卡。 */
    const val ENTRIES = "home-group-entries"
}

/**
 * 首页。
 *
 * Pixel 风格的分组列表：
 * 下一次服药（强调卡）→ 今日服药计划 → 服药记录 → 服药计划 / 设置 两个入口。
 *
 * **没有顶部标题栏**：首页不需要再报一遍自己的名字，那行字占的是老人的一屏。
 * 「服药记录」也不再是右上角那颗悬浮按钮——它是一组里的**一行**，
 * 点一下从底部滑出记录弹层。（那颗按钮塞在标题栏里本来就既不居中又过大。）
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    recordsViewModel: RecordsViewModel,
    onOpenReminder: (LocalPlan) -> Unit,
    onOpenPlans: () -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: () -> Unit = {},
    /** 回到前台时的节流同步（引擎内部会限流，不是每次都打后端）。 */
    onAutoSync: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    var showRecords by remember { mutableStateOf(false) }

    // 回到前台时重新算一遍"下一顿"（本地数据没变，但"现在几点"变了）。
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        // 回前台顺手同步一次（引擎里有限流，60 秒内不会重复打后端）。
        onAutoSync()
        onPauseOrDispose { }
    }

    // 状态栏那条留白由**外层** Scaffold 负责（它把 systemBars 的 padding
    // 应用在 NavHost 上，见 SmaApp）——首页自己不再套 Scaffold，
    // 更不要挂一个标题栏：老人第一眼要看到的是「下一顿什么时候吃」。
    HomeContent(
        state = state,
        syncStatus = syncStatus,
        onRetry = { viewModel.retry() },
        onOpenReminder = onOpenReminder,
        onOpenPlans = onOpenPlans,
        onOpenSettings = onOpenSettings,
        onOpenRecords = { showRecords = true },
        onSyncNow = onSyncNow,
        modifier = Modifier.fillMaxSize(),
    )

    if (showRecords) {
        RecordsSheet(
            viewModel = recordsViewModel,
            onDismiss = { showRecords = false },
            onSyncNow = onSyncNow,
        )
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
    state: UiState<HomeData>,
    onRetry: () -> Unit,
    onOpenReminder: (LocalPlan) -> Unit,
    onOpenPlans: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /** 打开服药记录底部弹层。默认空实现：仪器测试喂状态时不需要它。 */
    onOpenRecords: () -> Unit = {},
    onSyncNow: () -> Unit = {},
    modifier: Modifier = Modifier,
    syncStatus: SyncStatus = SyncStatus(),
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
            syncStatus = syncStatus,
            onOpenReminder = onOpenReminder,
            onOpenPlans = onOpenPlans,
            onOpenSettings = onOpenSettings,
            onOpenRecords = onOpenRecords,
            onSyncNow = onSyncNow,
            modifier = modifier,
        )
    }
}

@Composable
private fun TodayContent(
    today: HomeData,
    syncStatus: SyncStatus,
    onOpenReminder: (LocalPlan) -> Unit,
    onOpenPlans: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecords: () -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        if (syncStatus.pendingCount > 0 || syncStatus.lastError != null) {
            item {
                SyncStrip(syncStatus = syncStatus, onSyncNow = onSyncNow)
            }
        }

        item {
            Text(
                text = today.date,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            NextDoseCard(
                next = today.nextPlan,
                nextDate = today.nextDoseDate,
                nextDosePlan = today.nextDosePlan,
                onOpenReminder = onOpenReminder,
            )
        }

        item {
            SmaGroupCard(
                modifier = Modifier.testTag(HomeGroupTags.TODAY),
                header = "今日服药计划",
            ) {
                if (today.entries.isEmpty()) {
                    SmaGroupRow(
                        title = "今日暂无计划",
                        subtitle = "在「服药计划」里添加",
                        divider = false,
                    )
                } else {
                    today.entries.forEachIndexed { index, entry ->
                        SmaGroupRow(
                            title = "${entry.time}  ${entry.title}",
                            subtitle = null,
                            icon = Icons.Outlined.Medication,
                            iconBackground = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            divider = index != today.entries.lastIndex,
                            testTag = "plan-row-${entry.planLocalId}",
                            trailing = {
                                StatusLabel(entry.status)
                            },
                        )
                    }
                }
            }
        }

        // 服药记录：**单独一组**，放在「今日服药计划」下面、
        // 「服药计划 / 设置」上面。记录不是 tab、也不是一屏，
        // 它就是一个入口——点一下从底部滑出弹层。
        item {
            SmaGroupCard(modifier = Modifier.testTag(HomeGroupTags.RECORDS)) {
                SmaSettingsRow(
                    title = "服药记录",
                    icon = Icons.Outlined.History,
                    palette = IconPalette.HISTORY_LIGHT,
                    divider = false,
                    onClick = onOpenRecords,
                    trailing = { SmaChevron() },
                )
            }
        }

        item {
            SmaGroupCard(modifier = Modifier.testTag(HomeGroupTags.ENTRIES)) {
                SmaSettingsRow(
                    title = "服药计划",
                    icon = Icons.Outlined.EditCalendar,
                    palette = IconPalette.PLAN_LIGHT,
                    divider = true,
                    onClick = onOpenPlans,
                    trailing = { SmaChevron() },
                )
                SmaSettingsRow(
                    title = "设置",
                    icon = Icons.Outlined.Settings,
                    palette = IconPalette.NEUTRAL_LIGHT,
                    divider = false,
                    onClick = onOpenSettings,
                    trailing = { SmaChevron() },
                )
            }
        }
    }
}

/**
 * 待同步提示条。
 *
 * 本地优先之后网络出问题**不是**错误页，而是"还有几项没推给后端"。
 * 老人看到的是一句人话，不是一句技术报错。
 */
@Composable
private fun SyncStrip(syncStatus: SyncStatus, onSyncNow: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = syncStatus.lastError
                    ?: "还有 ${syncStatus.pendingCount} 项没同步到服务器",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            // 给一颗"再试一次"：网络刚回来时，老人不用等后台那一轮。
            // **按钮要够大**（64dp）——这是老人唯一的"现在就把改动推上去"的出口。
            SmaTextButton(onClick = onSyncNow) {
                Text("立即同步")
            }
        }
    }
}

/**
 * 下一次服药卡片。
 *
 * `next == null` 只有一种含义：**本地库说今天确实没有要吃的药**。
 * 「还没取到」由外层的三态处理，绝不会走到这里。
 */
@Composable
private fun NextDoseCard(
    next: LocalPlan?,
    nextDate: LocalDate?,
    nextDosePlan: LocalPlan?,
    onOpenReminder: (LocalPlan) -> Unit,
) {
    val displayedPlan = next ?: nextDosePlan
    if (displayedPlan == null) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
        ) {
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
                    color = MaterialTheme.colorScheme.onSurface,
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
            if (next == null && nextDate != null) {
                Text(
                    text = nextDate.displayDate(),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(Dimens.SpaceXs))
            }
            // 时间不合法时不能留白——空白看着像"没加载出来"，
            // 其实是这个计划的时间有问题（后端不校验 time，客户端表单会拦）。
            // 说清楚比留白强。
            if (TimeFormat.isValid(displayedPlan.time)) {
                Text(displayedPlan.time, style = MaterialTheme.typography.displaySmall)
            } else {
                Text(
                    "时间未设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(Dimens.SpaceMd))
            displayedPlan.medicines.forEach { medicine ->
                Text(
                    "${medicine.name} × ${medicine.count}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(vertical = Dimens.SpaceXs),
                )
            }
            Spacer(Modifier.height(Dimens.SpaceMd))
            // 白底蓝字：M3 默认的淡紫按钮压在浅蓝卡片上发灰，看不清。
            SmaTonalButton(
                onClick = { onOpenReminder(displayedPlan) },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                Text("查看提醒")
            }
        }
    }
}

private fun LocalDate.displayDate(): String {
    val today = LocalDate.now()
    return when (this) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        today.plusDays(2) -> "后天"
        else -> {
            val weekday = dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)
            "$weekday ${format(DateTimeFormatter.ofPattern("M月d日"))}"
        }
    }
}
