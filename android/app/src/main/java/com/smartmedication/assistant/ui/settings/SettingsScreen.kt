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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.data.prefs.SettingsStore
import kotlinx.coroutines.launch

/** 字号档位。给的是**带名字的三档**，不是百分比滑块——老人更容易理解"大/特大"。 */
private val FONT_SCALES = listOf(
    100 to "标准",
    115 to "大",
    130 to "特大",
)

/** 稍后提醒的时长档位。 */
private val SNOOZE_OPTIONS = listOf(10, 20, 30)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenPlans: () -> Unit,
    onRemindersToggled: suspend (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { SettingsStore(context) }

    val fontScale by store.fontScalePercentFlow().collectAsStateWithLifecycle(initialValue = 100)
    val snoozeMinutes by store.snoozeMinutesFlow().collectAsStateWithLifecycle(initialValue = 10)
    val remindersEnabled by store.remindersEnabledFlow().collectAsStateWithLifecycle(initialValue = true)

    var notificationsEnabled by remember {
        mutableStateOf(NotificationHelper.areNotificationsEnabled(context))
    }
    var exactAlarmsEnabled by remember {
        mutableStateOf(ReminderScheduler(context, store).canScheduleExactAlarms())
    }
    var fontScaleDialog by remember { mutableStateOf(false) }
    var snoozeDialog by remember { mutableStateOf(false) }

    // 用户可能刚在系统设置里改过权限，回到本页要重新读一遍。
    LifecycleResumeEffect(Unit) {
        notificationsEnabled = NotificationHelper.areNotificationsEnabled(context)
        exactAlarmsEnabled = ReminderScheduler(context, store).canScheduleExactAlarms()
        onPauseOrDispose { }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> notificationsEnabled = granted }

    Scaffold(
        topBar = { TopAppBar(title = { Text("设置") }) },
    ) { padding ->
        // 原来这里是普通 Column——七项设置在特大字号下小屏直接溢出，
        // 老人滑不动就看不到下面的「关于」。改成 LazyColumn。
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.EditCalendar, contentDescription = null) },
                    headlineContent = { Text("服药计划") },
                    supportingContent = { Text("查看与编辑服药计划") },
                    modifier = Modifier.clickable(onClick = onOpenPlans),
                )
                HorizontalDivider()
            }

            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Timer, contentDescription = null) },
                    headlineContent = { Text("提醒") },
                    supportingContent = { Text("到点提醒您按时服药") },
                    trailingContent = {
                        Switch(
                            checked = remindersEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    store.setRemindersEnabled(enabled)
                                    // 开关一变，闹钟就得重排：关掉要把已排的撤掉，
                                    // 打开要把它们排回来。
                                    onRemindersToggled(enabled)
                                }
                            },
                        )
                    },
                )
                HorizontalDivider()
            }

            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Notifications, contentDescription = null) },
                    headlineContent = { Text("通知提醒") },
                    supportingContent = {
                        Text(if (notificationsEnabled) "已开启，到点会弹出通知" else "未开启，收不到服药提醒")
                    },
                    trailingContent = {
                        if (!notificationsEnabled) {
                            TextButton(onClick = {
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
                HorizontalDivider()
            }

            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Alarm, contentDescription = null) },
                    headlineContent = { Text("精确闹钟") },
                    supportingContent = {
                        Text(
                            if (exactAlarmsEnabled) "已允许，提醒会准时送达"
                            else "未允许，提醒可能会延迟一会儿"
                        )
                    },
                    trailingContent = {
                        if (!exactAlarmsEnabled) {
                            TextButton(onClick = { openExactAlarmSettings(context) }) {
                                Text("去设置")
                            }
                        }
                    },
                )
                HorizontalDivider()
            }

            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.TextFields, contentDescription = null) },
                    headlineContent = { Text("字号") },
                    supportingContent = {
                        Text(FONT_SCALES.firstOrNull { it.first == fontScale }?.second ?: "标准")
                    },
                    modifier = Modifier.clickable { fontScaleDialog = true },
                )
                HorizontalDivider()
            }

            item {
                ListItem(
                    // 「稍后提醒时长」原来和「提醒」共用同一个 Timer 图标——
                    // 两个不同的设置长得一样，老人分不清。换一个专属的。
                    leadingContent = { Icon(Icons.Outlined.HourglassEmpty, contentDescription = null) },
                    headlineContent = { Text("稍后提醒时长") },
                    supportingContent = { Text("$snoozeMinutes 分钟") },
                    modifier = Modifier.clickable { snoozeDialog = true },
                )
                HorizontalDivider()
            }

            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Info, contentDescription = null) },
                    headlineContent = { Text("关于") },
                    supportingContent = {
                        Text(
                            "智能服药助手 v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                )
            }
        }
    }

    if (fontScaleDialog) {
        ChoiceDialog(
            title = "字号",
            options = FONT_SCALES.map { it.second },
            selectedIndex = FONT_SCALES.indexOfFirst { it.first == fontScale }.coerceAtLeast(0),
            onSelect = { index ->
                scope.launch { store.setFontScalePercent(FONT_SCALES[index].first) }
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
                scope.launch { store.setSnoozeMinutes(SNOOZE_OPTIONS[index]) }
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
