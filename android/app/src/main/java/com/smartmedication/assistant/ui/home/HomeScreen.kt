package com.smartmedication.assistant.ui.home

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Settings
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.alarm.NotificationHelper
import com.smartmedication.assistant.data.sync.SyncStatus
import com.smartmedication.assistant.domain.DoseTiming
import com.smartmedication.assistant.domain.DoseWindow
import com.smartmedication.assistant.domain.DoseWindowState
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.ErrorExit
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.SmaChevron
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaGroupCard
import com.smartmedication.assistant.ui.components.SmaGroupRow
import com.smartmedication.assistant.ui.components.SmaSettingsRow
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.components.StatusLabel
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.records.RecordsSheet
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.theme.IconPalette
import java.time.LocalDate
import java.time.LocalDateTime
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
    onOpenReminder: (Long) -> Unit,
    onOpenPlans: () -> Unit,
    /** 直接进「新建服药计划」表单。首页空态的那颗按钮用。 */
    onCreatePlan: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onNotify: (String) -> Unit,
    onSyncNow: () -> Unit = {},
    /** 回到前台时的节流同步（引擎内部会限流，不是每次都打后端）。 */
    onAutoSync: () -> Unit = {},
    /** 点击那一刻的当前时刻。注入是为了仪器测试能固定时间。 */
    now: () -> LocalDateTime = { LocalDateTime.now() },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    var showRecords by remember { mutableStateOf(false) }

    // 通知权限**不在这里自动弹**了（那是在老人还没看清这个 App 是干什么的
    // 时候先拦一道墙）。改成上下文触发：首页给一个「开启提醒」的入口，
    // 老人点了才问。
    //
    // ⚠️ **不授权的后果是通知被静默跳过** —— 老人开了 App 也收不到提醒，
    // 整个 App 就没用了。所以这个入口是「不弹窗」的必要配套。
    val context = LocalContext.current
    var notificationsEnabled by remember {
        mutableStateOf(NotificationHelper.areNotificationsEnabled(context))
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // 回调里再问一次：用户可能在系统弹窗里选了「不再询问」，
        // 那时 `areNotificationsEnabled` 才是真相。
        notificationsEnabled = NotificationHelper.areNotificationsEnabled(context)
    }
    LifecycleResumeEffect(Unit) {
        // 从系统设置里回来时，权限可能已经变了。
        notificationsEnabled = NotificationHelper.areNotificationsEnabled(context)
        onPauseOrDispose { }
    }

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
        onCreatePlan = onCreatePlan,
        onOpenSettings = onOpenSettings,
        onOpenRecords = { showRecords = true },
        onNotify = onNotify,
        onSyncNow = onSyncNow,
        showNotificationPrompt = !notificationsEnabled,
        onEnableNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                // 33 以下没有运行时权限：通知被关掉只能去系统设置里开。
                openAppNotificationSettings(context)
            }
        },
        now = now,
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
    onOpenReminder: (Long) -> Unit,
    onOpenPlans: () -> Unit = {},
    /** 直接进「新建服药计划」表单。首页空态的那颗按钮用。 */
    onCreatePlan: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /** 打开服药记录底部弹层。默认空实现：仪器测试喂状态时不需要它。 */
    onOpenRecords: () -> Unit = {},
    /** 提示条：走全局那一个（见 SmaApp），首页自己不要挂 SnackbarHost。 */
    onNotify: (String) -> Unit = {},
    onSyncNow: () -> Unit = {},
    modifier: Modifier = Modifier,
    syncStatus: SyncStatus = SyncStatus(),
    /**
     * 要不要显示「开启提醒」的入口。
     *
     * ⚠️ 通知权限改成**上下文触发**之后，未授权时通知会被**静默跳过**——
     * 老人开了 App 也收不到提醒。所以这个入口不是可选项。
     */
    showNotificationPrompt: Boolean = false,
    /** 点「开启提醒」：请求通知权限（33 以下是跳系统设置）。 */
    onEnableNotifications: () -> Unit = {},
    /** 点击那一刻的当前时刻。注入是为了仪器测试能固定时间。 */
    now: () -> LocalDateTime = { LocalDateTime.now() },
) {
    when (val current = state) {
        is UiState.Loading -> LoadingView(modifier.fillMaxSize())

        is UiState.Error -> LoadErrorView(
            message = current.message,
            exit = ErrorExit.Retry(onRetry),
            modifier = modifier.fillMaxSize(),
        )

        is UiState.Ready -> TodayContent(
            today = current.data,
            syncStatus = syncStatus,
            onOpenReminder = onOpenReminder,
            onOpenPlans = onOpenPlans,
            onCreatePlan = onCreatePlan,
            onOpenSettings = onOpenSettings,
            onOpenRecords = onOpenRecords,
            onNotify = onNotify,
            onSyncNow = onSyncNow,
            showNotificationPrompt = showNotificationPrompt,
            onEnableNotifications = onEnableNotifications,
            now = now,
            modifier = modifier,
        )
    }
}

@Composable
private fun TodayContent(
    today: HomeData,
    syncStatus: SyncStatus,
    onOpenReminder: (Long) -> Unit,
    onOpenPlans: () -> Unit,
    onCreatePlan: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecords: () -> Unit,
    onNotify: (String) -> Unit,
    onSyncNow: () -> Unit,
    showNotificationPrompt: Boolean,
    onEnableNotifications: () -> Unit,
    now: () -> LocalDateTime,
    modifier: Modifier = Modifier,
) {
    // 列表这一行属于**哪一天**——时间闸门要锚到它，不能锚到「点击时的今天」。
    // 前台跨零点没重算时，列表还是昨天的（date = 昨天），这时点昨天 23:50 那行
    // 才判得对。详见 DoseWindow 的类注释。
    val listDate = remember(today.date) {
        runCatching { LocalDate.parse(today.date) }.getOrElse { now().toLocalDate() }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        // ⚠️ **「开启提醒」放在最上面**：这是整个 App 成立的前提。
        // 通知没授权时提醒会被静默跳过——老人开了 App 也收不到提醒，
        // 而这条提示是**唯一**能让他知道这件事的地方。
        if (showNotificationPrompt) {
            item {
                NotificationPromptCard(onEnable = onEnableNotifications)
            }
        }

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
                nextTiming = today.nextTiming,
                hasPlans = today.hasPlans,
            )
        }

        item {
            SmaGroupCard(
                modifier = Modifier.testTag(HomeGroupTags.TODAY),
                header = "今日服药计划",
            ) {
                if (today.entries.isEmpty()) {
                    // ⚠️ **空态要分两种**（「没有计划」≠「今天不是服药日」）：
                    // 前者给一颗**可点**的「添加服药计划」——
                    // 原来那行写着「在「服药计划」里添加」却不可点，
                    // 真正的入口在下面另一张卡：第一次用的老人根本不知道要点哪里。
                    // 后者不给添加入口（计划已经有了），只说清「下次是几号」。
                    val emptyState = todayEmptyState(
                        hasPlans = today.hasPlans,
                        nextDoseDate = today.nextDoseDate?.toString(),
                    )
                    SmaGroupRow(
                        title = todayEmptyTitle(emptyState),
                        subtitle = todayEmptySubtitle(
                            emptyState,
                            today.nextDoseDate?.toString(),
                        ),
                        divider = false,
                    )
                    todayEmptyAction(emptyState)?.let { action ->
                        SmaButton(
                            onClick = onCreatePlan,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = Dimens.SpaceMd,
                                    end = Dimens.SpaceMd,
                                    bottom = Dimens.SpaceSm,
                                ),
                        ) {
                            Text(action.label)
                        }
                    }
                } else {
                    today.entries.forEachIndexed { index, entry ->
                        // ⚠️ **显示的是「生效时刻」**：这一顿被推迟过就显示推迟后的
                        // （08:10），原定时刻放在副标题里（「原定 08:00 · 已推迟」）。
                        val entryTime = displayDoseTime(entry.time, entry.delayedTime)
                        SmaGroupRow(
                            title = "$entryTime  ${entry.title}",
                            subtitle = delayedHint(entry.time, entry.delayedTime),
                            icon = Icons.Outlined.Medication,
                            iconBackground = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            divider = index != today.entries.lastIndex,
                            testTag = "plan-row-${entry.planLocalId}",
                            // 点计划行 = 进这一条的服药提醒页。
                            //
                            // 只在**这一顿的时间窗口内**才进得去
                            // （提前 10 分钟，见 DoseWindow）——
                            // 窗外点了不动，只弹一句提示。
                            //
                            // ⚠️ **闸门看的是「生效时刻」**：这一顿被推迟到 08:10，
                            // 就按 08:10 开窗——按原定的 08:00 判，
                            // 老人会在 08:00 之前被放进去（或被挡住），跟闹钟对不上。
                            //
                            // ⚠️ **到点之后一直进得去**，没有「晚侧」闸门：
                            // 「晚了」从不构成拒绝服务的理由；
                            // 而「待确认」（过了 +60 分还没确认）的唯一解药
                            // 就是打开提醒页 —— 挡在门外就是一句没人能执行的提示。
                            //
                            // ⚠️ **这一顿今天响过提醒 → 无视时刻一律放行**：
                            // 通知都发了，这一行就一定进得去。
                            // 闸门要同时看「列表算出来那天」与「点击那一刻的实时时钟」，
                            // 两个时钟一旦不一致（系统时间被拨过）就会误判成
                            // 「还没到 xx 的服药时间」—— 而通知刚刚才发过。
                            onClick = {
                                val alreadyReminded =
                                    entry.planLocalId in today.remindedPlanIds
                                when (
                                    DoseWindow.stateOf(
                                        planTime = entryTime,
                                        date = listDate,
                                        now = now(),
                                        alreadyReminded = alreadyReminded,
                                    )
                                ) {
                                    DoseWindowState.WITHIN -> onOpenReminder(entry.planLocalId)

                                    DoseWindowState.TOO_EARLY ->
                                        onNotify("还没到 $entryTime 的服药时间")

                                    // 列表停在昨天（App 停在前台跨了零点）。
                                    // 放进去的话，昨天那顿会被记到今天。
                                    DoseWindowState.EXPIRED ->
                                        onNotify("这一顿已经过期了，正在更新")
                                }
                            },
                            trailing = {
                                StatusLabel(entry.status)
                                // 「›」告诉老人这行能点进去。
                                SmaChevron()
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
 * 「开启提醒」的提示卡。
 *
 * 通知权限**不再一进 App 就弹**（那是在老人还没看清这个 App 是干什么的时候
 * 先拦一道墙）。改成上下文触发，就必须在首页给一个显眼的入口——
 * 未授权时 `NotificationHelper.showReminder` 会**静默跳过**，
 * 老人开了 App 也收不到提醒，整个 App 就没用了。
 */
@Composable
private fun NotificationPromptCard(onEnable: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = notificationPromptTitle(),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = notificationPromptSubtitle(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.width(Dimens.SpaceMd))
            SmaButton(onClick = onEnable) {
                Text(notificationPromptAction())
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
 *
 * ⚠️ **这张卡整体不可点**：以前它里面嵌着一颗「查看提醒」按钮，
 * 按钮和卡片两层，老人得点对地方。现在入口统一到「今日服药计划」的行
 * （那里有时间闸门），这张卡只负责**显示**下一顿。
 */
@Composable
private fun NextDoseCard(
    next: LocalPlan?,
    nextDate: LocalDate?,
    nextDosePlan: LocalPlan?,
    nextTiming: DoseTiming?,
    /** 本地库里有没有计划（区分「没计划」与「今天不是服药日」）。 */
    hasPlans: Boolean,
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
                    nextDoseCardTitle(hasPlans),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                // ⚠️ 一条计划都没有时要说清"接下来会怎样"：
                // 只说「还没有服药计划」，老人不知道添一条就能看到下一顿。
                nextDoseCardSubtitle(hasPlans)?.let { subtitle ->
                    Spacer(Modifier.height(Dimens.SpaceSm))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
            //
            // ⚠️ **显示的是「生效时刻」**：老人点了「10 分钟后提醒」，
            // 这一顿已经是 08:10 了 —— 显示 08:00 就是跟闹钟对着干。
            val scheduledTime = nextTiming?.scheduledTime ?: displayedPlan.time
            val delayedTime = nextTiming
                ?.takeIf { it.delayed }
                ?.effectiveTime
            val displayTime = displayDoseTime(scheduledTime, delayedTime)
            if (TimeFormat.isValid(displayTime)) {
                Text(displayTime, style = MaterialTheme.typography.displaySmall)
            } else {
                Text(
                    "时间未设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            // 推迟过就把原定时刻摆出来：老人一眼知道「不是我记错了，是我自己推迟的」。
            delayedHint(scheduledTime, delayedTime)?.let { hint ->
                Spacer(Modifier.height(Dimens.SpaceXs))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.titleMedium,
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
            // 这里**没有**按钮：入口在下面的「今日服药计划」的行上。
            // 但要说清楚**去哪点**——否则老人对着这张卡按半天什么也不会发生。
            Spacer(Modifier.height(Dimens.SpaceSm))
            Text(
                text = nextDoseCardGuide(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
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

/**
 * 跳到系统的「应用通知设置」页。
 *
 * 33 以下没有运行时通知权限：通知被关掉只能去系统设置里开。
 */
private fun openAppNotificationSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(intent) }
}
