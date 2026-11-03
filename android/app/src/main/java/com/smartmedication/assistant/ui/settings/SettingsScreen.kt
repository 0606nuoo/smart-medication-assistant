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
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.smartmedication.assistant.BuildConfig
import com.smartmedication.assistant.alarm.NotificationHelper
import com.smartmedication.assistant.alarm.ReminderScheduler

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onOpenPlans: () -> Unit) {
    val context = LocalContext.current

    var notificationsEnabled by remember {
        mutableStateOf(NotificationHelper.areNotificationsEnabled(context))
    }
    var exactAlarmsEnabled by remember {
        mutableStateOf(ReminderScheduler(context).canScheduleExactAlarms())
    }

    // 用户可能刚在系统设置里改过权限，回到本页要重新读一遍。
    LifecycleResumeEffect(Unit) {
        notificationsEnabled = NotificationHelper.areNotificationsEnabled(context)
        exactAlarmsEnabled = ReminderScheduler(context).canScheduleExactAlarms()
        onPauseOrDispose { }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> notificationsEnabled = granted }

    Scaffold(
        topBar = { TopAppBar(title = { Text("设置") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            ListItem(
                leadingContent = { Icon(Icons.Outlined.EditCalendar, contentDescription = null) },
                headlineContent = { Text("服药计划") },
                supportingContent = { Text("查看与编辑服药计划") },
                modifier = Modifier.clickable(onClick = onOpenPlans),
            )
            HorizontalDivider()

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
