package com.cfst.app.autotest

import android.content.Context

/**
 * 定时测速设置，times 为一天中的分钟数 (0..1439)
 */
data class AutoTestSettings(
    val enabled: Boolean = false,
    val times: List<Int> = emptyList(),
    val rounds: Int = 1,
    val wifiOnly: Boolean = true,
    val skipOnVpn: Boolean = true
) {
    companion object {
        const val MIN_ROUNDS = 1
        const val MAX_ROUNDS = 10

        private const val PREFS = "auto_test"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TIMES = "times"
        private const val KEY_ROUNDS = "rounds"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_SKIP_ON_VPN = "skip_on_vpn"

        fun load(context: Context): AutoTestSettings {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val times = (prefs.getString(KEY_TIMES, "") ?: "")
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .filter { it in 0 until 24 * 60 }
                .distinct()
                .sorted()
            return AutoTestSettings(
                enabled = prefs.getBoolean(KEY_ENABLED, false),
                times = times,
                rounds = prefs.getInt(KEY_ROUNDS, 1).coerceIn(MIN_ROUNDS, MAX_ROUNDS),
                wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
                skipOnVpn = prefs.getBoolean(KEY_SKIP_ON_VPN, true)
            )
        }

        fun save(context: Context, settings: AutoTestSettings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, settings.enabled)
                .putString(KEY_TIMES, settings.times.joinToString(","))
                .putInt(KEY_ROUNDS, settings.rounds.coerceIn(MIN_ROUNDS, MAX_ROUNDS))
                .putBoolean(KEY_WIFI_ONLY, settings.wifiOnly)
                .putBoolean(KEY_SKIP_ON_VPN, settings.skipOnVpn)
                .apply()
        }

        fun formatTime(minuteOfDay: Int): String {
            return String.format("%02d:%02d", minuteOfDay / 60, minuteOfDay % 60)
        }
    }
}
