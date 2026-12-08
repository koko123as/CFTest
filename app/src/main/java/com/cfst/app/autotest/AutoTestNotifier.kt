package com.cfst.app.autotest

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.cfst.app.MainActivity
import com.cfst.app.model.SpeedTestResult

object AutoTestNotifier {
    const val PROGRESS_NOTIFICATION_ID = 2001
    private const val RESULT_NOTIFICATION_ID = 2002
    private const val CHANNEL_PROGRESS = "auto_test_progress"
    private const val CHANNEL_RESULT = "auto_test_result"

    fun ensureChannels(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_PROGRESS, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("定时测速进度")
                .build()
        )
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_RESULT, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName("定时测速结果")
                .build()
        )
    }

    fun buildProgress(context: Context, text: String): Notification {
        val stopIntent = Intent(context, AutoTestService::class.java).setAction(AutoTestService.ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            context,
            3001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("定时测速进行中")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent(context))
            .addAction(0, "停止", stopPendingIntent)
            .build()
    }

    fun updateProgress(context: Context, text: String) {
        notifySafely(context, PROGRESS_NOTIFICATION_ID, buildProgress(context, text))
    }

    fun showResult(
        context: Context,
        best: SpeedTestResult?,
        total: Int,
        rounds: Int,
        error: String?,
        uploadStatus: String? = null
    ) {
        val builder = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))

        if (best == null) {
            val text = listOfNotNull(error ?: "共 $rounds 轮", uploadStatus).joinToString(" · ")
            builder.setContentTitle("定时测速完成，未找到可用 IP")
                .setContentText(text)
        } else {
            val speed = if (best.downloadSpeed > 0) " · ${String.format("%.2f", best.downloadSpeed)} MB/s" else ""
            val detail = "${String.format("%.0f", best.avgLatency)} ms$speed · ${best.regionCode}"
            builder.setContentTitle("最佳 IP：${best.ipAddress}")
                .setContentText(detail)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(
                            listOfNotNull(
                                detail,
                                "共 $rounds 轮，找到 $total 个可用 IP，已存入历史记录",
                                uploadStatus
                            ).joinToString("\n")
                        )
                )
                .addAction(0, "复制 IP", copyIntent(context, best.ipAddress))
        }
        notifySafely(context, RESULT_NOTIFICATION_ID, builder.build())
    }

    fun showMessage(context: Context, title: String, text: String) {
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        notifySafely(context, RESULT_NOTIFICATION_ID, notification)
    }

    private fun notifySafely(context: Context, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            3002,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun copyIntent(context: Context, ip: String): PendingIntent {
        val intent = Intent(context, AutoTestReceiver::class.java)
            .setAction(AutoTestReceiver.ACTION_COPY_IP)
            .putExtra(AutoTestReceiver.EXTRA_IP, ip)
        return PendingIntent.getBroadcast(
            context,
            3003,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
