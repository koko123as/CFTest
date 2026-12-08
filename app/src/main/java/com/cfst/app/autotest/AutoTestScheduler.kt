package com.cfst.app.autotest

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object AutoTestScheduler {
    const val ACTION_RUN = "com.cfst.app.action.AUTO_TEST_RUN"
    private const val REQUEST_RUN = 1001

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    fun nextTriggerMillis(times: List<Int>, nowMillis: Long = System.currentTimeMillis()): Long? {
        if (times.isEmpty()) return null
        return times.map { minuteOfDay ->
            val calendar = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
                set(Calendar.MINUTE, minuteOfDay % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (calendar.timeInMillis <= nowMillis) {
                calendar.add(Calendar.DAY_OF_YEAR, 1)
            }
            calendar.timeInMillis
        }.minOrNull()
    }

    /**
     * 按当前设置重新设定下一次闹钟；关闭或没有时间时只取消
     */
    fun reschedule(context: Context): Long? {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return null
        val pendingIntent = runPendingIntent(context)
        alarmManager.cancel(pendingIntent)

        val settings = AutoTestSettings.load(context)
        if (!settings.enabled) return null
        val triggerAt = nextTriggerMillis(settings.times) ?: return null

        try {
            if (canScheduleExact(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
        return triggerAt
    }

    private fun runPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, AutoTestReceiver::class.java).setAction(ACTION_RUN)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_RUN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
