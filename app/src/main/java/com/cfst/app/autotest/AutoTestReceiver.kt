package com.cfst.app.autotest

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * 应用内部广播：闹钟触发、通知里的复制按钮
 */
class AutoTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AutoTestScheduler.ACTION_RUN -> {
                AutoTestScheduler.reschedule(context)
                try {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, AutoTestService::class.java)
                    )
                } catch (e: Exception) {
                    AutoTestNotifier.showMessage(
                        context,
                        "定时测速未能启动",
                        "请在设置中授予精确闹钟权限，并允许应用后台运行"
                    )
                }
            }

            ACTION_COPY_IP -> {
                val ip = intent.getStringExtra(EXTRA_IP) ?: return
                val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
                clipboard.setPrimaryClip(ClipData.newPlainText("IP Address", ip))
                Toast.makeText(context, "已复制：$ip", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val ACTION_COPY_IP = "com.cfst.app.action.COPY_IP"
        const val EXTRA_IP = "ip"
    }
}

/**
 * 系统广播：开机、改时间/时区、应用更新、精确闹钟权限变化后重新设定闹钟
 */
class AutoTestRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AutoTestScheduler.reschedule(context)
    }
}
