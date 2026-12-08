package com.cfst.app.upload

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import com.cfst.app.model.SpeedTestResult
import com.cfst.app.speedtest.SpeedTestEngine
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * 通过 GitHub Contents API 写入 latest.json 和一份带时间的历史文件
 */
object GitHubUploader {
    private const val API = "https://api.github.com"
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    const val SOURCE_SCHEDULED = "scheduled"
    const val SOURCE_MANUAL = "manual"

    data class RunInfo(
        val source: String,
        val startedAt: Long,
        val finishedAt: Long,
        val rounds: Int,
        val network: String,
        val ipVersion: String,
        val config: SpeedTestEngine.TestConfig,
        val error: String?
    )

    fun buildReport(info: RunInfo, results: List<SpeedTestResult>): String {
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val root = JsonObject().apply {
            addProperty("schema", 1)
            addProperty("app", "CFTest")
            addProperty("source", info.source)
            addProperty("startedAt", isoFormat.format(Date(info.startedAt)))
            addProperty("finishedAt", isoFormat.format(Date(info.finishedAt)))
            addProperty("timeZone", TimeZone.getDefault().id)
            addProperty("rounds", info.rounds)
            addProperty("network", info.network)
            addProperty("ipVersion", info.ipVersion)
            info.error?.let { addProperty("error", it) }
            add("config", JsonObject().apply {
                addProperty("testCount", info.config.testCount)
                addProperty("pingCount", info.config.pingCount)
                addProperty("downloadTest", info.config.downloadTest)
                addProperty("downloadTestCount", info.config.downloadTestCount)
                addProperty("downloadDurationSec", info.config.downloadDuration / 1000)
                addProperty("speedLimitMBps", info.config.speedLimit)
                addProperty("latencyLimitMs", info.config.latencyLimit)
            })
            addProperty("resultCount", results.size)
            add("best", results.firstOrNull()?.let { toJson(it) })
            add("results", gson.toJsonTree(results.map { toJson(it) }))
        }
        return gson.toJson(root)
    }

    fun networkLabel(context: Context): String {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return "unknown"
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return "none"
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
    }

    private fun toJson(result: SpeedTestResult): JsonObject = JsonObject().apply {
        addProperty("ip", result.ipAddress)
        addProperty("colo", result.regionCode)
        addProperty("lossPercent", round2(result.packetLoss))
        addProperty("latencyMs", round2(result.avgLatency))
        addProperty("downloadMBps", round2(result.downloadSpeed))
        addProperty("sent", result.packetsSent)
        addProperty("received", result.packetsReceived)
    }

    private fun round2(value: Double): Double = Math.round(value * 100) / 100.0

    /**
     * 返回 null 表示成功，否则为错误说明
     */
    fun upload(settings: GitHubUploadSettings, report: String, finishedAt: Long, source: String): String? {
        if (!settings.isComplete) return "GitHub 上传设置不完整"
        val dir = settings.directory.trim().trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date(finishedAt))
        val month = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(finishedAt))
        val message = "chore: $source speed test result $stamp"
        return try {
            putFile(settings, "${dir}history/$month/$stamp.json", report, message)
                ?: putFile(settings, "${dir}latest.json", report, message)
        } catch (e: Exception) {
            "上传失败：${e.message}"
        }
    }

    /**
     * 检查 Token 能否访问仓库、仓库是否私有
     */
    fun checkRepo(settings: GitHubUploadSettings): String {
        if (!settings.isComplete) return "请填写 owner/repo 和 Token"
        return try {
            client.newCall(request(settings, "/repos/${settings.repo.trim()}").get().build()).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val body = JsonParser.parseString(response.body?.string() ?: "{}").asJsonObject
                        val isPrivate = body.get("private")?.asBoolean ?: false
                        val canPush = body.getAsJsonObject("permissions")?.get("push")?.asBoolean ?: false
                        when {
                            !canPush -> "连接成功，但 Token 没有写入权限"
                            isPrivate -> "连接成功：私有仓库，可写入"
                            else -> "连接成功：公开仓库，可写入，结果所有人可见"
                        }
                    }
                    401 -> "Token 无效或已过期"
                    404 -> "找不到仓库，或 Token 无权访问"
                    else -> "检查失败：HTTP ${response.code}"
                }
            }
        } catch (e: Exception) {
            "检查失败：${e.message}"
        }
    }

    private fun putFile(settings: GitHubUploadSettings, path: String, content: String, message: String): String? {
        val repo = settings.repo.trim()
        val branch = settings.branch.trim().ifEmpty { GitHubUploadSettings.DEFAULT_BRANCH }
        val sha = existingSha(settings, path, branch)
        val body = JsonObject().apply {
            addProperty("message", message)
            addProperty("branch", branch)
            addProperty(
                "content",
                Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            )
            sha?.let { addProperty("sha", it) }
        }
        val call = request(settings, "/repos/$repo/contents/$path")
            .put(gson.toJson(body).toRequestBody(jsonType))
            .build()
        client.newCall(call).execute().use { response ->
            if (response.isSuccessful) return null
            return when (response.code) {
                401 -> "Token 无效或已过期"
                403 -> "Token 没有写入权限"
                404 -> "找不到仓库或分支 $branch"
                409, 422 -> "写入冲突 (HTTP ${response.code})"
                else -> "上传失败：HTTP ${response.code}"
            }
        }
    }

    private fun existingSha(settings: GitHubUploadSettings, path: String, branch: String): String? {
        val call = request(settings, "/repos/${settings.repo.trim()}/contents/$path?ref=$branch").get().build()
        client.newCall(call).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = JsonParser.parseString(response.body?.string() ?: "{}")
            return if (body.isJsonObject) body.asJsonObject.get("sha")?.asString else null
        }
    }

    private fun request(settings: GitHubUploadSettings, path: String): Request.Builder {
        return Request.Builder()
            .url(API + path)
            .header("Authorization", "Bearer ${settings.token.trim()}")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
    }
}
