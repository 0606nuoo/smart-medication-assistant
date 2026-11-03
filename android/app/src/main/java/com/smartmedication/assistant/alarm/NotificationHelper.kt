package com.smartmedication.assistant.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.smartmedication.assistant.MainActivity
import com.smartmedication.assistant.R

/**
 * 服药提醒的通知。
 *
 * 通知渠道必须**高优先级**且带声音与振动——这是"按时服药"这个产品核心能力
 * 的最后一环，通知不响就等于没有。
 */
object NotificationHelper {

    fun createChannel(context: Context) {
        val channel = NotificationChannel(
            AlarmContracts.CHANNEL_ID,
            "服药提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "到点提醒您按时服药"
            enableVibration(true)
            enableLights(true)
            setShowBadge(true)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /**
     * 发一条服药提醒。
     *
     * 通知内容用**排闹钟时带上的快照**，而不是现去问后端：
     * 到点那一刻网络可能正好不通，而"没收到提醒"是这个 App 最不能接受的失败。
     * 快照在每次同步计划时更新。
     */
    fun showReminder(
        context: Context,
        planId: Int,
        title: String,
        time: String,
        medicines: List<String>,
    ) {
        if (!areNotificationsEnabled(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(AlarmContracts.EXTRA_OPEN_PLAN_ID, planId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            planId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val medicineText = medicines.joinToString("\n")
        val notification = NotificationCompat.Builder(context, AlarmContracts.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("该服药了")
            .setContentText("$title $time")
            .setStyle(NotificationCompat.BigTextStyle().bigText(medicineText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(planId, notification)
        } catch (e: SecurityException) {
            // 用户没给通知权限：发不出去就发不出去，但不能因此崩掉。
        }
    }

    fun areNotificationsEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()
}
