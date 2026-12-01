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

    /**
     * 通知呼吸灯的颜色：Pixel 主色 `#1A73E8`。
     *
     * 渠道一旦创建就**改不了**（`createNotificationChannel` 对已存在的渠道
     * 只更新名字和描述），所以换颜色得改渠道 id、让系统新建一个。
     */
    private const val NotificationLightColor = 0xFF1A73E8.toInt()

    fun createChannel(context: Context) {
        val channel = NotificationChannel(
            AlarmContracts.CHANNEL_ID,
            "服药提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "到点提醒您按时服药"
            enableVibration(true)
            enableLights(true)
            // 呼吸灯的颜色：Pixel 主色。
            // 原来开了灯却不给颜色，系统只能用默认色调——老人分不出这是服药提醒。
            setLightColor(NotificationLightColor)
            setShowBadge(true)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /**
     * 发一条服药提醒。
     *
     * 通知内容用**排闹钟时带上的快照**，而不是现去问任何人：
     * 到点那一刻网络可能正好不通，而"没收到提醒"是这个 App 最不能接受的失败。
     * 快照在每次重排闹钟时更新。
     */
    fun showReminder(
        context: Context,
        planLocalId: Long,
        title: String,
        time: String,
        medicines: List<String>,
        isSnooze: Boolean = false,
    ) {
        if (!areNotificationsEnabled(context)) return

        // 通知 id 与闹钟请求码共用同一个槽位号（见 [reminderSlotId]）。
        // 越界时宁可漏提醒，也不能截断成别的 id——那会把通知发到另一条计划上。
        val notificationId = try {
            reminderSlotId(planLocalId)
        } catch (e: IllegalArgumentException) {
            android.util.Log.w(
                "NotificationHelper",
                "通知槽位号越界，跳过发送通知：$planLocalId",
            )
            return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(AlarmContracts.EXTRA_OPEN_PLAN_LOCAL_ID, planLocalId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 标题为空（快照损坏或兜底排的闹钟）时给一句能看懂的话，
        // 老人不该收到一条没有计划名的提醒。
        val planName = title.ifBlank { "服药计划" }
        val medicineText = medicines.joinToString("\n")
        val notification = NotificationCompat.Builder(context, AlarmContracts.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (isSnooze) "该服药了（稍后提醒）" else "该服药了")
            .setContentText("$planName $time".trim())
            .setStyle(NotificationCompat.BigTextStyle().bigText(medicineText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            // 用户没给通知权限：发不出去就发不出去，但不能因此崩掉。
        }
    }

    /**
     * 撤掉某条计划的服药通知。
     *
     * 通知 id 就是 [reminderSlotId] 换算出的槽位号（见 [showReminder]），
     * 所以「这条计划的通知」与「这条计划的闹钟」用的是同一个 id，对得上。
     *
     * `setAutoCancel(true)` 只在**用户点了通知**时生效——
     * 从首页进提醒页、或者直接确认了服用，通知还挂在通知栏里。
     * 「这一顿已经处理完了」就该把它撤掉。
     */
    fun cancelReminder(context: Context, planLocalId: Long) {
        val notificationId = try {
            reminderSlotId(planLocalId)
        } catch (e: IllegalArgumentException) {
            // 撤不掉只是通知还挂在通知栏里；**不能因此把后面的步骤也带崩**——
            // 确认服用还要撤稍后提醒、标记今天已处理，崩在那儿会让这一顿药再响一次。
            android.util.Log.w(
                "NotificationHelper",
                "通知槽位号越界，跳过撤除通知：$planLocalId",
            )
            return
        }
        NotificationManagerCompat.from(context).cancel(notificationId)
    }

    fun areNotificationsEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()
}
