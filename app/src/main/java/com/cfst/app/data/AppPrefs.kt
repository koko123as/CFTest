package com.cfst.app.data

import android.content.Context
import com.cfst.app.model.SpeedTestResult
import com.cfst.app.speedtest.SpeedTestEngine
import com.cfst.app.utils.IpRangeParser
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 前台界面与后台定时测速共用的持久化读写
 */
object AppPrefs {
    const val APP_PREFS = "app_prefs"
    const val IP_CACHE = "ip_cache"

    const val IP_FILE_KEY = "ip_file_content"
    const val IP_VERSION_KEY = "ip_version_info"
    const val IP_UPDATE_TIME_KEY = "ip_update_time"
    const val IPV4_FILE_KEY = "ipv4_file_content"
    const val IPV6_FILE_KEY = "ipv6_file_content"
    const val IPV4_UPDATE_TIME_KEY = "ipv4_update_time"
    const val IPV6_UPDATE_TIME_KEY = "ipv6_update_time"
    const val CLOUDFLARE_IPV4_URL = "https://www.cloudflare.com/ips-v4"
    const val CLOUDFLARE_IPV6_URL = "https://www.cloudflare.com/ips-v6"
    const val HISTORY_RECORDS_KEY = "history_records"
    const val PREF_TEST_COUNT = "pref_test_count"
    const val PREF_PING_COUNT = "pref_ping_count"
    const val PREF_MAX_CONCURRENT_PINGS = "pref_max_concurrent_pings"
    const val PREF_ENABLE_DOWNLOAD_TEST = "pref_enable_download_test"
    const val PREF_DOWNLOAD_TEST_COUNT = "pref_download_test_count"
    const val PREF_DOWNLOAD_DURATION = "pref_download_duration"
    const val PREF_SPEED_LIMIT = "pref_speed_limit"
    const val PREF_LATENCY_LIMIT = "pref_latency_limit"
    const val PREF_USE_PROXY = "pref_use_proxy"
    const val PREF_PROXY_URL = "pref_proxy_url"
    const val PREF_USE_IPV6 = "pref_use_ipv6"
    const val PREF_ENABLE_TARGET_PROBE = "pref_enable_target_probe"
    const val PREF_TARGET_DOMAIN = "pref_target_domain"
    const val PREF_TARGET_WS_PATH = "pref_target_ws_path"

    const val MAX_HISTORY_RECORDS = 100

    private val gson = Gson()
    private val historyLock = Any()

    fun loadUseIpv6(context: Context): Boolean {
        return context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_USE_IPV6, false)
    }

    fun loadTestConfig(context: Context): SpeedTestEngine.TestConfig {
        val prefs = context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
        return SpeedTestEngine.TestConfig(
            testCount = prefs.getInt(PREF_TEST_COUNT, 100),
            pingCount = prefs.getInt(PREF_PING_COUNT, 3),
            downloadTest = prefs.getBoolean(PREF_ENABLE_DOWNLOAD_TEST, true),
            downloadDuration = prefs.getInt(PREF_DOWNLOAD_DURATION, 10) * 1000L,
            speedLimit = prefs.getFloat(PREF_SPEED_LIMIT, 0f).toDouble(),
            latencyLimit = prefs.getFloat(PREF_LATENCY_LIMIT, 0f).toDouble(),
            downloadTestCount = prefs.getInt(PREF_DOWNLOAD_TEST_COUNT, 20),
            maxConcurrentPings = prefs.getInt(PREF_MAX_CONCURRENT_PINGS, 8),
            enableTargetProbe = prefs.getBoolean(PREF_ENABLE_TARGET_PROBE, false),
            targetDomain = prefs.getString(PREF_TARGET_DOMAIN, "") ?: "",
            targetWsPath = prefs.getString(PREF_TARGET_WS_PATH, "") ?: ""
        )
    }

    fun loadIpContent(context: Context, useIpv6: Boolean): String {
        val defaultContent = if (useIpv6) BuiltInIpRanges.IPV6 else BuiltInIpRanges.IPV4
        val cacheKey = if (useIpv6) IPV6_FILE_KEY else IPV4_FILE_KEY
        val prefs = context.getSharedPreferences(IP_CACHE, Context.MODE_PRIVATE)
        return prefs.getString(cacheKey, null)
            ?: prefs.getString(IP_FILE_KEY, defaultContent)
            ?: defaultContent
    }

    fun loadIpRanges(context: Context, useIpv6: Boolean): List<IpRangeParser.IpRange> {
        val ranges = IpRangeParser.parseIpFile(loadIpContent(context, useIpv6))
        if (ranges.isNotEmpty()) return ranges
        return IpRangeParser.parseIpFile(if (useIpv6) BuiltInIpRanges.IPV6 else BuiltInIpRanges.IPV4)
    }

    fun loadHistory(context: Context): List<List<SpeedTestResult>> {
        val prefs = context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
        val historyJson = prefs.getString(HISTORY_RECORDS_KEY, "[]") ?: "[]"
        val outerType = TypeToken.getParameterized(List::class.java, String::class.java).type
        val resultType = TypeToken.getParameterized(List::class.java, SpeedTestResult::class.java).type
        val jsonStringList: List<String> = try {
            gson.fromJson(historyJson, outerType) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        return jsonStringList.mapNotNull { jsonStr ->
            try {
                gson.fromJson<List<SpeedTestResult>>(jsonStr, resultType)
            } catch (e: Exception) {
                null
            }
        }
    }

    fun saveHistory(context: Context, records: List<List<SpeedTestResult>>) {
        synchronized(historyLock) {
            val historyJson = gson.toJson(records.take(MAX_HISTORY_RECORDS).map { gson.toJson(it) })
            context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(HISTORY_RECORDS_KEY, historyJson)
                .commit()
        }
    }

    fun prependHistory(context: Context, results: List<SpeedTestResult>) {
        if (results.isEmpty()) return
        synchronized(historyLock) {
            saveHistory(context, listOf(results) + loadHistory(context))
        }
    }
}
