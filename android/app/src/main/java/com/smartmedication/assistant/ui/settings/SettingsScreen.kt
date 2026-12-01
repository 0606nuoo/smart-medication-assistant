package com.smartmedication.assistant.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.BuildConfig
import com.smartmedication.assistant.alarm.NotificationHelper
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.SmaChevron
import com.smartmedication.assistant.ui.components.SmaGroupCard
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.components.SmaSettingsRow
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.theme.IconPalette
import kotlinx.coroutines.launch

/** 字号档位。给的是**带名字的三档**，不是百分比滑块——老人更容易理解"大/特大"。 */
private val FONT_SCALES = listOf(
    100 to "标准",
    115 to "大",
    130 to "特大",
)

/** 稍后提醒的时长档位。 */
private val SNOOZE_OPTIONS = listOf(10, 20, 30)

/**
 * 设置页。
 *
 * Pixel 风格：浅灰底 + 白色圆角分组卡片 + 圆形彩色图标片 + 双行文字。
 * 现有的条目**一个不少**，只是重新分组；另外加了「同步」一组——
 * 本地优先之后，设备上的人必须能看到"这份数据到底推没推给服务器"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onRemindersToggled: suspend (Boolean) -> Unit,
    onBack: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val fontScale by viewModel.fontScalePercent.collectAsStateWithLifecycle()
    val snoozeMinutes by viewModel.snoozeMinutes.collectAsStateWithLifecycle()
    val remindersEnabled by viewModel.remindersEnabled.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()

    var notificationsEnabled by remember {
        mutableStateOf(NotificationHelper.areNotificationsEnabled(context))
    }
    // 调度器由容器创建（界面不自己 new 一个存储出来），这里只问它一句。
    var exactAlarmsEnabled by remember {
        mutableStateOf(viewModel.canScheduleExactAlarms())
    }
    var fontScaleDialog by remember { mutableStateOf(false) }
    var snoozeDialog by remember { mutableStateOf(false) }

    // 用户可能刚在系统设置里改过权限，回到本页要重新读一遍。
    LifecycleResumeEffect(Unit) {
        notificationsEnabled = NotificationHelper.areNotificationsEnabled(context)
        exactAlarmsEnabled = viewModel.canScheduleExactAlarms()
        onPauseOrDispose { }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> notificationsEnabled = granted }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = { BackButton(onBack = onBack) },
            )
        },
    ) { padding ->
        // 原来这里是普通 Column——七项设置在特大字号下小屏直接溢出，
        // 老人滑不动就看不到下面的「关于」。改成 LazyColumn。
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(Dimens.ScreenPadding),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            item {
                SmaGroupCard(header = "提醒") {
                    SmaSettingsRow(
                        title = "提醒",
                        subtitle = "到点提醒您按时服药",
                        icon = Icons.Outlined.Notifications,
                        palette = IconPalette.REMINDER_LIGHT,
                        divider = true,
                        trailing = {
                            Switch(
                                checked = remindersEnabled,
                                onCheckedChange = { enabled ->
                                    viewModel.setRemindersEnabled(enabled)
                                    // 开关一变，闹钟就得重排：关掉要把已排的撤掉，
                                    // 打开要把它们排回来。
                                    scope.launch { onRemindersToggled(enabled) }
                                },
                            )
                        },
                    )

                    SmaSettingsRow(
                        title = "通知提醒",
                        subtitle = if (notificationsEnabled) {
                            "已开启，到点会弹出通知"
                        } else {
                            "未开启，收不到服药提醒"
                        },
                        icon = Icons.Outlined.NotificationsActive,
                        palette = IconPalette.NOTIFICATION_LIGHT,
                        divider = true,
                        trailing = {
                            if (!notificationsEnabled) {
                                SmaTextButton(onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(
                                            android.Manifest.permission.POST_NOTIFICATIONS
                                        )
                                    } else {
                                        openAppNotificationSettings(context)
                                    }
                                }) {
                                    Text("开启")
                                }
                            }
                        },
                    )

                    SmaSettingsRow(
                        title = "精确闹钟",
                        subtitle = if (exactAlarmsEnabled) {
                            "已允许，提醒会准时送达"
                        } else {
                            "未允许，提醒可能会延迟一会儿"
                        },
                        icon = Icons.Outlined.Alarm,
                        palette = IconPalette.ALARM_LIGHT,
                        divider = true,
                        trailing = {
                            if (!exactAlarmsEnabled) {
                                SmaTextButton(onClick = { openExactAlarmSettings(context) }) {
                                    Text("去设置")
                                }
                            }
                        },
                    )

                    SmaSettingsRow(
                        title = "稍后提醒时长",
                        subtitle = "$snoozeMinutes 分钟",
                        icon = Icons.Outlined.HourglassEmpty,
                        palette = IconPalette.SNOOZE_LIGHT,
                        divider = false,
                        onClick = { snoozeDialog = true },
                        trailing = { SmaChevron() },
                    )
                }
            }

            item {
                SmaGroupCard(header = "显示") {
                    SmaSettingsRow(
                        title = "字号",
                        subtitle = FONT_SCALES.firstOrNull { it.first == fontScale }?.second ?: "标准",
                        icon = Icons.Outlined.TextFields,
                        palette = IconPalette.TEXT_LIGHT,
                        divider = false,
                        onClick = { fontScaleDialog = true },
                        trailing = { SmaChevron() },
                    )
                }
            }

            item {
                SmaGroupCard(header = "同步") {
                    SmaSettingsRow(
                        title = "立即同步",
                        // ⚠️ **正在同步时要有反馈**：老人点了之后界面毫无变化，
                        // 会以为没点着——于是连点，或者干脆去找别的地方。
                        subtitle = syncRowSubtitle(syncStatus),
                        icon = Icons.Outlined.Sync,
                        palette = IconPalette.NEUTRAL_LIGHT,
                        divider = true,
                        // 正在同步时不可点：再点一次 = 并发跑两轮同步。
                        enabled = canTriggerSync(syncStatus),
                        onClick = {
                            scope.launch {
                                val result = viewModel.sync()
                                onNotify(
                                    result.error ?: "同步完成，服务器上已是最新",
                                )
                            }
                        },
                        trailing = if (syncStatus.running) {
                            {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                        } else {
                            null
                        },
                    )

                    SmaSettingsRow(
                        title = "上次同步",
                        subtitle = syncStatus.lastError
                            ?: syncStatus.lastSyncAtMillis?.let { "同步成功（${formatTime(it)}）" }
                            ?: "还没同步过",
                        icon = Icons.Outlined.History,
                        palette = IconPalette.NEUTRAL_LIGHT,
                        divider = false,
                    )
                }
            }

            item {
                SmaGroupCard {
                    SmaSettingsRow(
                        title = "关于",
                        subtitle = "智能服药助手 v${BuildConfig.VERSION_NAME}",
                        icon = Icons.Outlined.Info,
                        palette = IconPalette.NEUTRAL_LIGHT,
                        divider = false,
                    )
                }
            }
        }
    }

    if (fontScaleDialog) {
        ChoiceDialog(
            title = "字号",
            options = FONT_SCALES.map { it.second },
            selectedIndex = FONT_SCALES.indexOfFirst { it.first == fontScale }.coerceAtLeast(0),
            onSelect = { index ->
                viewModel.setFontScalePercent(FONT_SCALES[index].first)
                fontScaleDialog = false
            },
            onDismiss = { fontScaleDialog = false },
        )
    }

    if (snoozeDialog) {
        ChoiceDialog(
            title = "稍后提醒时长",
            options = SNOOZE_OPTIONS.map { "$it 分钟" },
            selectedIndex = SNOOZE_OPTIONS.indexOf(snoozeMinutes).coerceAtLeast(0),
            onSelect = { index ->
                viewModel.setSnoozeMinutes(SNOOZE_OPTIONS[index])
                snoozeDialog = false
            },
            onDismiss = { snoozeDialog = false },
        )
    }
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEachIndexed { index, label ->
                    ListItem(
                        headlineContent = { Text(label) },
                        leadingContent = {
                            RadioButton(
                                selected = index == selectedIndex,
                                onClick = { onSelect(index) },
                            )
                        },
                        modifier = Modifier.clickable { onSelect(index) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 上次同步的时刻（HH:mm）。 */
private fun formatTime(millis: Long): String =
    java.time.Instant.ofEpochMilli(millis)
        .atZone(java.time.ZoneId.systemDefault())
        .toLocalTime()
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

private fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(intent) }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            .setData(Uri.fromParts("package", context.packageName, null))
        runCatching { context.startActivity(intent) }
    } else {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
        runCatching { context.startActivity(intent) }
    }
}
