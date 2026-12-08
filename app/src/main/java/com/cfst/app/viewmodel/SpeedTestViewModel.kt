package com.cfst.app.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cfst.app.autotest.AutoTestState
import com.cfst.app.data.AppPrefs
import com.cfst.app.data.BuiltInIpRanges
import com.cfst.app.model.SpeedTestResult
import com.cfst.app.upload.GitHubUploadSettings
import com.cfst.app.upload.GitHubUploader
import com.cfst.app.speedtest.SpeedTestEngine
import com.cfst.app.utils.IpRangeParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 测速 ViewModel
 */
class SpeedTestViewModel(private val application: Application) : ViewModel() {
    
    // 测速引擎
    private val engine = SpeedTestEngine()
    
    private val builtInIpv4Ranges = BuiltInIpRanges.IPV4
    private val builtInIpv6Ranges = BuiltInIpRanges.IPV6

    // UI 状态
    private val _isTesting = MutableStateFlow(false)
    val isTesting: StateFlow<Boolean> = _isTesting.asStateFlow()
    
    private val _progress = MutableStateFlow(SpeedTestEngine.TestProgress(0, 100, "", ""))
    val progress: StateFlow<SpeedTestEngine.TestProgress> = _progress.asStateFlow()
    
    private val _results = MutableStateFlow<List<SpeedTestResult>>(emptyList())
    val results: StateFlow<List<SpeedTestResult>> = _results.asStateFlow()
    
    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()
    
    // 配置状态
    private val _testCount = MutableStateFlow(100)
    val testCount: StateFlow<Int> = _testCount.asStateFlow()
    
    private val _pingCount = MutableStateFlow(3)
    val pingCount: StateFlow<Int> = _pingCount.asStateFlow()

    private val _maxConcurrentPings = MutableStateFlow(8)
    val maxConcurrentPings: StateFlow<Int> = _maxConcurrentPings.asStateFlow()
    
    private val _enableDownloadTest = MutableStateFlow(true)
    val enableDownloadTest: StateFlow<Boolean> = _enableDownloadTest.asStateFlow()
    
    private val _speedLimit = MutableStateFlow(0.0)
    val speedLimit: StateFlow<Double> = _speedLimit.asStateFlow()
    
    private val _latencyLimit = MutableStateFlow(0.0)
    val latencyLimit: StateFlow<Double> = _latencyLimit.asStateFlow()
    
    // 新增配置状态
    private val _downloadTestCount = MutableStateFlow(20)
    val downloadTestCount: StateFlow<Int> = _downloadTestCount.asStateFlow()

    private val _downloadDuration = MutableStateFlow(10)
    val downloadDuration: StateFlow<Int> = _downloadDuration.asStateFlow()

    private val _useProxy = MutableStateFlow(false)
    val useProxy: StateFlow<Boolean> = _useProxy.asStateFlow()
    
    private val _proxyUrl = MutableStateFlow("")
    val proxyUrl: StateFlow<String> = _proxyUrl.asStateFlow()
    
    private val _useIpv6 = MutableStateFlow(false)
    val useIpv6: StateFlow<Boolean> = _useIpv6.asStateFlow()

    private val _useSpecifiedIpSegments = MutableStateFlow(false)
    val useSpecifiedIpSegments: StateFlow<Boolean> = _useSpecifiedIpSegments.asStateFlow()

    private val _availableIpSegments = MutableStateFlow<List<String>>(emptyList())
    val availableIpSegments: StateFlow<List<String>> = _availableIpSegments.asStateFlow()

    private val _selectedSpecifiedIpSegments = MutableStateFlow<Set<String>>(emptySet())
    val selectedSpecifiedIpSegments: StateFlow<Set<String>> = _selectedSpecifiedIpSegments.asStateFlow()
    
    // 新增配置状态：结果排序方式
    private val _sortByLatency = MutableStateFlow(false)
    val sortByLatency: StateFlow<Boolean> = _sortByLatency.asStateFlow()

    // 统一配置状态：目标域名/节点连通性校验
    private val _enableTargetProbe = MutableStateFlow(false)
    val enableTargetProbe: StateFlow<Boolean> = _enableTargetProbe.asStateFlow()

    private val _targetDomain = MutableStateFlow("")
    val targetDomain: StateFlow<String> = _targetDomain.asStateFlow()

    private val _targetWsPath = MutableStateFlow("")
    val targetWsPath: StateFlow<String> = _targetWsPath.asStateFlow()
    
    // IP 范围 - 默认使用内置 IPv4
    private var ipRanges: List<IpRangeParser.IpRange> = IpRangeParser.parseIpFile(builtInIpv4Ranges)
    
    // 历史记录相关
    private val _historyRecords = MutableStateFlow<List<List<SpeedTestResult>>>(emptyList())
    val historyRecords: StateFlow<List<List<SpeedTestResult>>> = _historyRecords.asStateFlow()
    
    // GitHub 原始 URL
    private val githubRawUrl = "https://raw.githubusercontent.com/XIU2/CloudflareSpeedTest/master/"

    // 镜像网站前缀列表（用于拼接在 GitHub URL 前面）
    // 注意：这些镜像可能会失效，如果失效请手动更新或使用自定义镜像
    private val mirrorPrefixes = listOf(
        // 原来的 4 个
        "https://ghps.cc/",
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.vip/",
        // 新增的 4 个
        "https://ghproxy.cc/",
        "https://ghproxy.net/",
        "https://ghproxy.click/"
    )
    
    companion object {
        // 本地存储 IP 和版本信息的键
        private const val IP_FILE_KEY = AppPrefs.IP_FILE_KEY
        private const val IP_VERSION_KEY = AppPrefs.IP_VERSION_KEY
        private const val IP_UPDATE_TIME_KEY = AppPrefs.IP_UPDATE_TIME_KEY
        private const val IPV4_FILE_KEY = AppPrefs.IPV4_FILE_KEY
        private const val IPV6_FILE_KEY = AppPrefs.IPV6_FILE_KEY
        private const val IPV4_UPDATE_TIME_KEY = AppPrefs.IPV4_UPDATE_TIME_KEY
        private const val IPV6_UPDATE_TIME_KEY = AppPrefs.IPV6_UPDATE_TIME_KEY
        private const val CLOUDFLARE_IPV4_URL = AppPrefs.CLOUDFLARE_IPV4_URL
        private const val CLOUDFLARE_IPV6_URL = AppPrefs.CLOUDFLARE_IPV6_URL
        // 历史记录相关键
        private const val HISTORY_RECORDS_KEY = AppPrefs.HISTORY_RECORDS_KEY
        // 全量配置持久化键
        private const val PREF_TEST_COUNT = AppPrefs.PREF_TEST_COUNT
        private const val PREF_PING_COUNT = AppPrefs.PREF_PING_COUNT
        private const val PREF_MAX_CONCURRENT_PINGS = AppPrefs.PREF_MAX_CONCURRENT_PINGS
        private const val PREF_ENABLE_DOWNLOAD_TEST = AppPrefs.PREF_ENABLE_DOWNLOAD_TEST
        private const val PREF_DOWNLOAD_TEST_COUNT = AppPrefs.PREF_DOWNLOAD_TEST_COUNT
        private const val PREF_DOWNLOAD_DURATION = AppPrefs.PREF_DOWNLOAD_DURATION
        private const val PREF_SPEED_LIMIT = AppPrefs.PREF_SPEED_LIMIT
        private const val PREF_LATENCY_LIMIT = AppPrefs.PREF_LATENCY_LIMIT
        private const val PREF_USE_PROXY = AppPrefs.PREF_USE_PROXY
        private const val PREF_PROXY_URL = AppPrefs.PREF_PROXY_URL
        private const val PREF_USE_IPV6 = AppPrefs.PREF_USE_IPV6
        private const val PREF_ENABLE_TARGET_PROBE = AppPrefs.PREF_ENABLE_TARGET_PROBE
        private const val PREF_TARGET_DOMAIN = AppPrefs.PREF_TARGET_DOMAIN
        private const val PREF_TARGET_WS_PATH = AppPrefs.PREF_TARGET_WS_PATH
        
        /**
         * ViewModel Factory
         */
        fun createFactory(application: Application): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(SpeedTestViewModel::class.java)) {
                        return SpeedTestViewModel(application) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class")
                }
            }
        }
    }
    
    init {
        // 延迟初始化，避免在构造函数中访问 SharedPreferences
        viewModelScope.launch {
            // 应用启动时加载本地 IP 列表
            loadLocalIpRanges()
            // 应用启动时加载历史记录
            loadHistoryRecords()
            launch {
                AutoTestState.historyVersion.collect { version ->
                    if (version > 0) loadHistoryRecords()
                }
            }
            // 应用启动时加载全量持久化配置
            try {
                val prefs = application.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                _testCount.value = prefs.getInt(PREF_TEST_COUNT, 100)
                _pingCount.value = prefs.getInt(PREF_PING_COUNT, 3)
                _maxConcurrentPings.value = prefs.getInt(PREF_MAX_CONCURRENT_PINGS, 8)
                _enableDownloadTest.value = prefs.getBoolean(PREF_ENABLE_DOWNLOAD_TEST, true)
                _downloadTestCount.value = prefs.getInt(PREF_DOWNLOAD_TEST_COUNT, 20)
                _downloadDuration.value = prefs.getInt(PREF_DOWNLOAD_DURATION, 10)
                _speedLimit.value = prefs.getFloat(PREF_SPEED_LIMIT, 0f).toDouble()
                _latencyLimit.value = prefs.getFloat(PREF_LATENCY_LIMIT, 0f).toDouble()
                _useProxy.value = prefs.getBoolean(PREF_USE_PROXY, false)
                _proxyUrl.value = prefs.getString(PREF_PROXY_URL, "") ?: ""
                _useIpv6.value = prefs.getBoolean(PREF_USE_IPV6, false)
                _enableTargetProbe.value = prefs.getBoolean(PREF_ENABLE_TARGET_PROBE, false)
                _targetDomain.value = prefs.getString(PREF_TARGET_DOMAIN, "") ?: ""
                _targetWsPath.value = prefs.getString(PREF_TARGET_WS_PATH, "") ?: ""
            } catch (e: Exception) {
                // 忽略读取错误
            }
            
            // 监听排序方式变化，重新排序当前结果
            _sortByLatency.collect { sortByLatency ->
                val currentResults = _results.value
                if (currentResults.isNotEmpty()) {
                    val sortedResults = if (sortByLatency) {
                        currentResults.sortedBy { it.avgLatency }
                    } else {
                        currentResults.sortedByDescending { it.downloadSpeed }
                    }
                    _results.value = sortedResults
                }
            }
        }
    }
    
    /**
     * 更新测试数量
     */
    private fun savePref(action: (android.content.SharedPreferences.Editor) -> Unit) {
        try {
            val prefs = application.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            val editor = prefs.edit()
            action(editor)
            editor.apply()
        } catch (e: Exception) {
            // 忽略持久化错误
        }
    }

    fun updateTestCount(count: Int) {
        _testCount.value = count
        savePref { it.putInt(PREF_TEST_COUNT, count) }
    }

    fun updatePingCount(count: Int) {
        _pingCount.value = count
        savePref { it.putInt(PREF_PING_COUNT, count) }
    }

    fun updateMaxConcurrentPings(count: Int) {
        _maxConcurrentPings.value = count
        savePref { it.putInt(PREF_MAX_CONCURRENT_PINGS, count) }
    }

    fun updateEnableDownloadTest(enabled: Boolean) {
        _enableDownloadTest.value = enabled
        savePref { it.putBoolean(PREF_ENABLE_DOWNLOAD_TEST, enabled) }
    }

    fun updateSpeedLimit(limit: Double) {
        _speedLimit.value = limit
        savePref { it.putFloat(PREF_SPEED_LIMIT, limit.toFloat()) }
    }

    fun updateLatencyLimit(limit: Double) {
        _latencyLimit.value = limit
        savePref { it.putFloat(PREF_LATENCY_LIMIT, limit.toFloat()) }
    }

    fun updateDownloadTestCount(count: Int) {
        _downloadTestCount.value = count
        savePref { it.putInt(PREF_DOWNLOAD_TEST_COUNT, count) }
    }

    fun updateDownloadDuration(seconds: Int) {
        _downloadDuration.value = seconds
        savePref { it.putInt(PREF_DOWNLOAD_DURATION, seconds) }
    }

    fun updateUseProxy(use: Boolean) {
        _useProxy.value = use
        savePref { it.putBoolean(PREF_USE_PROXY, use) }
    }

    fun updateProxyUrl(url: String) {
        _proxyUrl.value = url
        savePref { it.putString(PREF_PROXY_URL, url) }
    }

    fun updateEnableTargetProbe(enabled: Boolean) {
        _enableTargetProbe.value = enabled
        savePref { it.putBoolean(PREF_ENABLE_TARGET_PROBE, enabled) }
    }

    fun updateTargetDomain(domain: String) {
        _targetDomain.value = domain
        savePref { it.putString(PREF_TARGET_DOMAIN, domain) }
    }

    fun updateTargetWsPath(path: String) {
        _targetWsPath.value = path
        savePref { it.putString(PREF_TARGET_WS_PATH, path) }
    }
    
    /**
     * 加载自定义 IP 文件内容
     */
    fun loadIpRanges(content: String) {
        val parsedRanges = IpRangeParser.parseIpFile(content)
        ipRanges = parsedRanges
        _availableIpSegments.value = extractIpSegments(content)
        trimSelectedSpecifiedIpSegments()
        _statusMessage.value = "已加载 ${ipRanges.size} 个 IP 段"
    }

    fun updateUseSpecifiedIpSegments(enabled: Boolean) {
        _useSpecifiedIpSegments.value = enabled
    }

    fun toggleSpecifiedIpSegment(segment: String) {
        val updated = _selectedSpecifiedIpSegments.value.toMutableSet()
        if (!updated.add(segment)) {
            updated.remove(segment)
        }
        _selectedSpecifiedIpSegments.value = updated
    }

    fun clearSpecifiedIpSegments() {
        _selectedSpecifiedIpSegments.value = emptySet()
    }

    fun selectAllSpecifiedIpSegments() {
        _selectedSpecifiedIpSegments.value = _availableIpSegments.value.toSet()
    }
    
    /**
     * 加载历史记录
     */
    private fun loadHistoryRecords() {
        viewModelScope.launch {
            _historyRecords.value = withContext(Dispatchers.IO) {
                try {
                    AppPrefs.loadHistory(application)
                } catch (e: Exception) {
                    emptyList()
                }
            }
        }
    }

    /**
     * 保存历史记录到本地存储
     */
    private fun saveHistoryRecordsToStorage() {
        val records = _historyRecords.value
        viewModelScope.launch(Dispatchers.IO) {
            try {
                AppPrefs.saveHistory(application, records)
            } catch (e: Exception) {
                _statusMessage.value = "保存历史记录失败：${e.message}"
            }
        }
    }

    /**
     * 保存当前测速结果到历史记录
     */
    fun saveCurrentResultsToHistory() {
        val currentResults = _results.value
        if (currentResults.isNotEmpty()) {
            val newHistory = _historyRecords.value.toMutableList()
            newHistory.add(0, currentResults)
            if (newHistory.size > 100) {
                newHistory.removeLast()
            }
            _historyRecords.value = newHistory
            _statusMessage.value = "已保存本次测速结果到历史记录 (${_historyRecords.value.size} 条)"
            saveHistoryRecordsToStorage()
        }
    }

    private val _isUploading = MutableStateFlow(false)
    val isUploading: StateFlow<Boolean> = _isUploading.asStateFlow()

    /**
     * 手动把一组结果上传到 GitHub，定时测速的结果由后台服务自动上传
     */
    fun uploadResults(results: List<SpeedTestResult>) {
        if (results.isEmpty() || _isUploading.value) return
        viewModelScope.launch {
            _isUploading.value = true
            val message = withContext(Dispatchers.IO) {
                val settings = GitHubUploadSettings.load(application)
                if (!settings.isComplete) {
                    "请先在设置的定时自动测速中填写 GitHub 仓库和 Token"
                } else {
                    val info = GitHubUploader.RunInfo(
                        source = GitHubUploader.SOURCE_MANUAL,
                        startedAt = results.minOf { it.testTime },
                        finishedAt = results.maxOf { it.testTime },
                        rounds = 1,
                        network = GitHubUploader.networkLabel(application),
                        ipVersion = if (_useIpv6.value) "IPv6" else "IPv4",
                        config = AppPrefs.loadTestConfig(application),
                        error = null
                    )
                    val report = GitHubUploader.buildReport(info, results)
                    GitHubUploader.upload(settings, report, info.finishedAt, info.source)
                        ?: "已上传 ${results.size} 个结果到 GitHub"
                }
            }
            _isUploading.value = false
            _statusMessage.value = message
            Toast.makeText(application, message, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 删除指定索引的历史记录
     */
    fun deleteHistoryRecord(index: Int) {
        if (index >= 0 && index < _historyRecords.value.size) {
            val newHistory = _historyRecords.value.toMutableList()
            newHistory.removeAt(index)
            _historyRecords.value = newHistory
            _statusMessage.value = "已删除历史记录，剩余 ${_historyRecords.value.size} 条记录"
            saveHistoryRecordsToStorage()
        }
    }

    /**
     * 清空所有历史记录
     */
    fun clearAllHistoryRecords() {
        _historyRecords.value = emptyList()
        _statusMessage.value = "已清空所有历史记录"
        saveHistoryRecordsToStorage()
    }

    /**
     * 获取最新一次的历史记录
     */
    fun getLatestHistoryRecord(): List<SpeedTestResult>? {
        return _historyRecords.value.firstOrNull()
    }
    
    /**
     * 更新是否使用 IPv6
     */
    fun updateUseIpv6(use: Boolean) {
        _useIpv6.value = use
        _useSpecifiedIpSegments.value = false
        _selectedSpecifiedIpSegments.value = emptySet()
        savePref { it.putBoolean(PREF_USE_IPV6, use) }
    }

    /**
     * 一键恢复全部设置为官方推荐默认值
     */
    fun resetToDefaultSettings() {
        _testCount.value = 100
        _pingCount.value = 3
        _maxConcurrentPings.value = 8
        _enableDownloadTest.value = true
        _downloadTestCount.value = 20
        _downloadDuration.value = 10
        _speedLimit.value = 0.0
        _latencyLimit.value = 0.0
        _useProxy.value = false
        _proxyUrl.value = ""
        _useIpv6.value = false
        _useSpecifiedIpSegments.value = false
        _selectedSpecifiedIpSegments.value = emptySet()
        _enableTargetProbe.value = false
        _targetDomain.value = ""
        _targetWsPath.value = ""

        savePref { editor ->
            editor.putInt(PREF_TEST_COUNT, 100)
            editor.putInt(PREF_PING_COUNT, 3)
            editor.putInt(PREF_MAX_CONCURRENT_PINGS, 8)
            editor.putBoolean(PREF_ENABLE_DOWNLOAD_TEST, true)
            editor.putInt(PREF_DOWNLOAD_TEST_COUNT, 20)
            editor.putInt(PREF_DOWNLOAD_DURATION, 10)
            editor.putFloat(PREF_SPEED_LIMIT, 0f)
            editor.putFloat(PREF_LATENCY_LIMIT, 0f)
            editor.putBoolean(PREF_USE_PROXY, false)
            editor.putString(PREF_PROXY_URL, "")
            editor.putBoolean(PREF_USE_IPV6, false)
            editor.putBoolean(PREF_ENABLE_TARGET_PROBE, false)
            editor.putString(PREF_TARGET_DOMAIN, "")
            editor.putString(PREF_TARGET_WS_PATH, "")
        }

        loadLocalIpRanges()
        _statusMessage.value = "已恢复默认推荐设置"
        Toast.makeText(application, "已恢复默认推荐设置", Toast.LENGTH_SHORT).show()
    }

    /**
     * 获取镜像网站列表（返回完整 URL）
     */
    fun getMirrorSites(): List<String> {
        return mirrorPrefixes.map { ensureEndsWithSlash(it) + githubRawUrl }
    }

    /**
     * 更新结果排序方式
     */
    fun updateSortByLatency(sortByLatency: Boolean) {
        _sortByLatency.value = sortByLatency
    }

    private fun extractIpSegments(content: String): List<String> {
        return content.replace("\uFEFF", "")
            .lines()
            .map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
    }

    private fun trimSelectedSpecifiedIpSegments() {
        val available = _availableIpSegments.value.toSet()
        _selectedSpecifiedIpSegments.value = _selectedSpecifiedIpSegments.value.filterTo(linkedSetOf()) {
            it in available
        }
    }

    private fun getDefaultIpContent(): String {
        return if (_useIpv6.value) builtInIpv6Ranges else builtInIpv4Ranges
    }

    private fun getCurrentIpCacheKey(): String {
        return if (_useIpv6.value) IPV6_FILE_KEY else IPV4_FILE_KEY
    }

    private fun getCurrentUpdateTimeKey(): String {
        return if (_useIpv6.value) IPV6_UPDATE_TIME_KEY else IPV4_UPDATE_TIME_KEY
    }

    private fun applyIpContent(content: String) {
        ipRanges = IpRangeParser.parseIpFile(content)
        _availableIpSegments.value = extractIpSegments(content)
        trimSelectedSpecifiedIpSegments()
    }
    
    /**
     * 从本地存储获取 IP 范围
     */
    fun loadLocalIpRanges() {
        try {
            val sharedPreferences = application.getSharedPreferences("ip_cache", Context.MODE_PRIVATE)
            val updateTime = sharedPreferences.getString(getCurrentUpdateTimeKey(), "") ?:
                sharedPreferences.getString(IP_UPDATE_TIME_KEY, "") ?: ""
            val defaultContent = getDefaultIpContent()
            val localContent = sharedPreferences.getString(getCurrentIpCacheKey(), null)
                ?: sharedPreferences.getString(IP_FILE_KEY, defaultContent)
                ?: defaultContent

            applyIpContent(localContent)

            _statusMessage.value = if (updateTime.isNotEmpty()) {
                "已加载本地 ${if (_useIpv6.value) "IPv6" else "IPv4"} 列表 (更新于：$updateTime)"
            } else {
                "已加载默认 ${if (_useIpv6.value) "IPv6" else "IPv4"} 列表 ${ipRanges.size} 个 IP 段"
            }
        } catch (e: Exception) {
            applyIpContent(getDefaultIpContent())
            _statusMessage.value = "加载 ${if (_useIpv6.value) "IPv6" else "IPv4"} 列表失败，使用默认列表 ${ipRanges.size} 个 IP 段"
        }
    }

    fun fetchCloudflareIpRanges() {
        viewModelScope.launch {
            try {
                val ipVersion = if (_useIpv6.value) "IPv6" else "IPv4"
                val requestUrl = if (_useIpv6.value) CLOUDFLARE_IPV6_URL else CLOUDFLARE_IPV4_URL
                _statusMessage.value = "正在从 Cloudflare 获取最新 $ipVersion 地址..."

                val client = OkHttpClient.Builder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .build()

                val content = fetchContent(client, requestUrl)
                val normalizedContent = content
                    ?.trim()
                    ?.split(Regex("\\s+"))
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("\n")
                    .orEmpty()
                val parsedRanges = IpRangeParser.parseIpFile(normalizedContent)

                if (normalizedContent.isBlank() || parsedRanges.isEmpty()) {
                    val msg = "从 Cloudflare 获取 $ipVersion 地址失败：返回内容无效"
                    _statusMessage.value = msg
                    Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
                    return@launch
                }

                applyIpContent(normalizedContent)
                val updateTime = java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm",
                    java.util.Locale.getDefault()
                ).format(java.util.Date())

                val sharedPreferences = application.getSharedPreferences("ip_cache", Context.MODE_PRIVATE)
                with(sharedPreferences.edit()) {
                    putString(getCurrentIpCacheKey(), normalizedContent)
                    putString(getCurrentUpdateTimeKey(), updateTime)
                    apply()
                }

                val msg = "已从 Cloudflare 获取 ${parsedRanges.size} 个 $ipVersion IP 段"
                _statusMessage.value = msg
                Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val msg = "从 Cloudflare 获取最新 IP 失败：${e.message}"
                _statusMessage.value = msg
                Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }
    
    /**
     * 从 GitHub 获取最新的 IP 地址并存储到本地
     */
    fun fetchGithubIpRanges() {
        viewModelScope.launch {
            try {
                _statusMessage.value = "正在从 GitHub 获取最新 IP 地址..."

                // 自定义镜像网址是 URL 前缀，不是 HTTP 代理
                val client = OkHttpClient.Builder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .build()

                val fileName = if (_useIpv6.value) "ipv6.txt" else "ip.txt"
                var githubContent: String? = null
                var lastError: String? = null

                val urlsToTry = mutableListOf<String>()

                if (_useProxy.value && _proxyUrl.value.isNotBlank()) {
                    buildMirrorRequestUrl(_proxyUrl.value, fileName)?.let { customUrl ->
                        urlsToTry.add(customUrl)
                        _statusMessage.value = "尝试从自定义镜像获取：$customUrl"
                    }
                }

                mirrorPrefixes.mapNotNull { buildMirrorRequestUrl(it, fileName) }
                    .forEach { urlsToTry.add(it) }

                urlsToTry.add("${githubRawUrl}${fileName}")

                val uniqueUrls = urlsToTry.filter { it.isNotBlank() }.distinct()

                // 依次尝试每个 URL
                for (url in uniqueUrls) {
                    try {
                        val content = fetchContent(client, url)
                        if (!content.isNullOrEmpty()) {
                            val trimmedContent = content.trim()
                            if (trimmedContent.startsWith("<!DOCTYPE", ignoreCase = true) ||
                                trimmedContent.startsWith("<html", ignoreCase = true) ||
                                trimmedContent.startsWith("<!--")) {
                                lastError = "镜像返回 HTML 页面，可能访问受限"
                                continue
                            }

                            // 直接解析检查是否包含真正的 IP
                            val parsedRanges = IpRangeParser.parseIpFile(content)
                            if (parsedRanges.isNotEmpty()) {
                                githubContent = content
                                break
                            } else {
                                lastError = "返回内容格式不正确，并未解析到有效 IP 列表"
                            }
                        }
                    } catch (e: Exception) {
                        lastError = "请求失败：${e.message}"
                    }
                }

                if (!githubContent.isNullOrEmpty()) {
                    val resolvedContent = githubContent ?: ""
                    val sharedPreferences = application.getSharedPreferences("ip_cache", Context.MODE_PRIVATE)
                    // 根据 IPv4/IPv6 选择对应的本地缓存内容进行比较
                    val localContent = sharedPreferences.getString(getCurrentIpCacheKey(), null)
                        ?: sharedPreferences.getString(IP_FILE_KEY, getDefaultIpContent())
                        ?: getDefaultIpContent()

                    // 解析 GitHub 获取的内容
                    val parsedRanges = IpRangeParser.parseIpFile(resolvedContent)

                    if (parsedRanges.isNotEmpty()) {
                        // 解析成功，检查是否需要更新
                        if (resolvedContent.trim() != localContent.trim()) {
                            applyIpContent(resolvedContent)

                            val updateTime = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                            val msg = "已从 GitHub 获取 ${parsedRanges.size} 个 IP 段，已保存到本地"
                            _statusMessage.value = msg
                            Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()

                            with(sharedPreferences.edit()) {
                                putString(getCurrentIpCacheKey(), resolvedContent)
                                putString(getCurrentUpdateTimeKey(), updateTime)
                                apply()
                            }
                        } else {
                            val msg = "IP 列表已是最新版本，无需更新"
                            _statusMessage.value = msg
                            Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        // 解析失败，说明获取的内容格式不正确
                        val msg = "从 GitHub 获取 IP 地址失败：内容格式不正确（非 CIDR 格式）"
                        _statusMessage.value = msg
                        Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val msg = "从 GitHub 获取 IP 地址失败：${lastError ?: "无法访问任何源"}"
                    _statusMessage.value = "$msg\n建议：1.检查网络 2.切换镜像 3.使用自定义镜像"
                    Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                val msg = "从 GitHub 获取 IP 地址失败：${e.message}"
                _statusMessage.value = msg
                Toast.makeText(application, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * 获取内容的辅助函数
     */
    private suspend fun fetchContent(client: OkHttpClient, url: String): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .build()
            
            val response = withContext(Dispatchers.IO) {
                client.newCall(request).execute()
            }
            
            if (response.isSuccessful) {
                response.body?.string()
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun ensureEndsWithSlash(value: String): String {
        var normalized = value.trim()
        if (normalized.isEmpty()) return ""
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
            normalized = "https://" + normalized.removePrefix("//")
        }
        normalized = normalized.replace("\\", "/")
        return if (normalized.endsWith("/")) normalized else "$normalized/"
    }

    private fun buildMirrorRequestUrl(prefix: String, fileName: String): String? {
        if (prefix.isBlank()) return null
        val normalized = ensureEndsWithSlash(prefix)
        return if (normalized.contains("raw.githubusercontent.com")) {
            normalized + fileName
        } else {
            normalized + githubRawUrl + fileName
        }
    }
    
    /**
     * 开始测速
     */
    fun startTest() {
        if (_isTesting.value) return
        if (ipRanges.isEmpty()) {
            _statusMessage.value = "请先加载 IP 段文件"
            return
        }

        val activeIpRanges = if (_useSpecifiedIpSegments.value) {
            val selectedSegments = _availableIpSegments.value.filter { it in _selectedSpecifiedIpSegments.value }
            if (selectedSegments.isEmpty()) {
                _statusMessage.value = "请先选择至少一个指定 IP 段"
                return
            }
            IpRangeParser.parseIpFile(selectedSegments.joinToString("\n"))
        } else {
            ipRanges
        }

        if (activeIpRanges.isEmpty()) {
            _statusMessage.value = "当前选择的 IP 段无效，请重新选择"
            return
        }

        if (!AutoTestState.tryAcquire()) {
            _statusMessage.value = "定时测速正在后台运行，请稍后再试"
            return
        }

        viewModelScope.launch {
            _isTesting.value = true
            _results.value = emptyList()
            _statusMessage.value = "开始测速..."

            val config = SpeedTestEngine.TestConfig(
                testCount = _testCount.value,
                pingCount = _pingCount.value,
                downloadTest = _enableDownloadTest.value,
                downloadDuration = _downloadDuration.value * 1000L,  // 秒转毫秒
                speedLimit = _speedLimit.value,
                latencyLimit = _latencyLimit.value,
                downloadTestCount = _downloadTestCount.value,
                maxConcurrentPings = _maxConcurrentPings.value,
                enableTargetProbe = _enableTargetProbe.value,
                targetDomain = _targetDomain.value,
                targetWsPath = _targetWsPath.value
            )

            val currentResults = mutableListOf<SpeedTestResult>()

            try {
                engine.startTest(
                    ipRanges = activeIpRanges,
                    config = config,
                    onProgress = { progress ->
                        _progress.value = progress
                        _statusMessage.value = progress.status
                    },
                    onResult = { result ->
                        currentResults.add(result)
                        _results.value = if (_sortByLatency.value) {
                            currentResults.sortedBy { it.avgLatency }
                        } else {
                            currentResults.sortedByDescending { it.downloadSpeed }
                        }
                    },
                    onComplete = { finalResults ->
                        val sortedResults = if (_sortByLatency.value) {
                            finalResults.sortedBy { it.avgLatency }
                        } else {
                            finalResults.sortedByDescending { it.downloadSpeed }
                        }
                        _results.value = sortedResults
                        _isTesting.value = false
                        _statusMessage.value = if (finalResults.isNotEmpty()) {
                            "测速完成，找到 ${finalResults.size} 个可用 IP"
                        } else {
                            "测速完成，未找到可用 IP"
                        }
                        saveCurrentResultsToHistory()
                    }
                )
            } catch (e: java.io.IOException) {
                _isTesting.value = false
                _statusMessage.value = "测速失败：${e.message}"
            } catch (e: Exception) {
                _isTesting.value = false
                _statusMessage.value = "测速失败：${e.message}"
            } finally {
                AutoTestState.release()
            }
        }
    }
    
    /**
     * 停止测速
     */
    fun stopTest() {
        engine.stopTest()
        _statusMessage.value = "正在停止测速..."
    }
    
    /**
     * 复制 IP 到剪贴板
     */
    fun copyIp(ip: String) {
        val clipboard = application.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("IP Address", ip)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(application, "已复制：$ip", Toast.LENGTH_SHORT).show()
    }
    
    /**
     * 导出结果为 CSV
     */
    fun exportResults(): String {
        val builder = StringBuilder()
        builder.appendLine(SpeedTestResult.getCsvHeader())
        _results.value.forEach { result ->
            builder.appendLine(result.toCsvString())
        }
        return builder.toString()
    }
    
    /**
     * 获取最佳 IP
     */
    fun getBestIp(): SpeedTestResult? {
        return _results.value.firstOrNull()
    }

    /**
     * 清空当前测速结果
     */
    fun clearResults() {
        if (!_isTesting.value) {
            _results.value = emptyList()
            _statusMessage.value = "已清空测速结果"
        }
    }
}
