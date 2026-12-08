package com.cfst.app.autotest

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.cfst.app.data.AppPrefs
import com.cfst.app.model.SpeedTestResult
import com.cfst.app.speedtest.SpeedTestEngine
import com.cfst.app.upload.GitHubUploadSettings
import com.cfst.app.upload.GitHubUploader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 前台服务：按保存的设置连跑若干轮测速，合并结果后写入历史并通知
 */
class AutoTestService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var currentEngine: SpeedTestEngine? = null
    @Volatile private var stopRequested = false
    private var lastProgressAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            currentEngine?.stopTest()
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }

        AutoTestNotifier.ensureChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            AutoTestNotifier.PROGRESS_NOTIFICATION_ID,
            AutoTestNotifier.buildProgress(this, "准备中..."),
            type
        )

        if (job?.isActive == true) return START_NOT_STICKY

        stopRequested = false
        job = scope.launch {
            val wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CFST:AutoTest")
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
            try {
                runAutoTest()
            } finally {
                if (wakeLock?.isHeld == true) wakeLock.release()
                ServiceCompat.stopForeground(this@AutoTestService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        currentEngine?.stopTest()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runAutoTest() {
        val settings = AutoTestSettings.load(this)
        networkSkipReason(settings)?.let { reason ->
            AutoTestNotifier.showMessage(this, "定时测速已跳过", reason)
            return
        }
        if (!AutoTestState.tryAcquire()) {
            AutoTestNotifier.showMessage(this, "定时测速已跳过", "当前正在手动测速")
            return
        }

        AutoTestState.setRunning(true)
        try {
            val startedAt = System.currentTimeMillis()
            val useIpv6 = AppPrefs.loadUseIpv6(this)
            val config = AppPrefs.loadTestConfig(this)
            val ranges = AppPrefs.loadIpRanges(this, useIpv6)
            val allResults = mutableListOf<SpeedTestResult>()
            var lastError: String? = null
            var completedRounds = 0

            for (round in 1..settings.rounds) {
                if (stopRequested) break
                val engine = SpeedTestEngine()
                currentEngine = engine
                try {
                    engine.startTest(
                        ipRanges = ranges,
                        config = config,
                        onProgress = { progress ->
                            reportProgress("第 $round/${settings.rounds} 轮 · ${progress.status}")
                        },
                        onResult = {},
                        onComplete = { results -> allResults.addAll(results) }
                    )
                } catch (e: Exception) {
                    lastError = e.message
                } finally {
                    currentEngine = null
                }
                completedRounds = round
            }

            val merged = mergeResults(allResults, config.downloadTest)
            if (merged.isNotEmpty()) {
                AppPrefs.prependHistory(this, merged)
                AutoTestState.notifyHistoryChanged()
            }
            val uploadStatus = uploadIfEnabled(
                GitHubUploader.RunInfo(
                    startedAt = startedAt,
                    finishedAt = System.currentTimeMillis(),
                    rounds = completedRounds,
                    network = networkLabel(),
                    ipVersion = if (useIpv6) "IPv6" else "IPv4",
                    config = config,
                    error = lastError
                ),
                merged
            )
            AutoTestNotifier.showResult(
                this, merged.firstOrNull(), merged.size, completedRounds, lastError, uploadStatus
            )
        } finally {
            AutoTestState.setRunning(false)
            AutoTestState.release()
        }
    }

    private fun uploadIfEnabled(info: GitHubUploader.RunInfo, results: List<SpeedTestResult>): String? {
        val settings = GitHubUploadSettings.load(this)
        if (!settings.enabled) return null
        reportProgress("正在上传到 GitHub...", force = true)
        val report = GitHubUploader.buildReport(info, results)
        return GitHubUploader.upload(settings, report, info.finishedAt)?.let { "GitHub：$it" }
            ?: "已上传到 GitHub"
    }

    private fun networkLabel(): String {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return "unknown"
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return "none"
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
    }

    private fun reportProgress(text: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastProgressAt < PROGRESS_INTERVAL_MS) return
        lastProgressAt = now
        AutoTestNotifier.updateProgress(this, text)
    }

    private fun networkSkipReason(settings: AutoTestSettings): String? {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return null
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?: return "当前没有网络连接"
        if (settings.skipOnVpn && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return "检测到 VPN/代理，测速结果会不准确"
        }
        if (settings.wifiOnly &&
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        ) {
            return "当前不是 Wi-Fi 等不计流量网络"
        }
        return null
    }

    private fun mergeResults(results: List<SpeedTestResult>, byDownload: Boolean): List<SpeedTestResult> {
        val bestPerIp = results.groupBy { it.ipAddress }.values.map { sameIp ->
            if (byDownload) sameIp.maxByOrNull { it.downloadSpeed }!! else sameIp.minOrNull()!!
        }
        return if (byDownload) {
            bestPerIp.sortedWith(compareByDescending<SpeedTestResult> { it.downloadSpeed }.thenBy { it.avgLatency })
        } else {
            bestPerIp.sorted()
        }
    }

    companion object {
        const val ACTION_STOP = "com.cfst.app.action.AUTO_TEST_STOP"
        private const val PROGRESS_INTERVAL_MS = 1000L
        private const val WAKE_LOCK_TIMEOUT_MS = 60 * 60 * 1000L
    }
}
