package com.cfst.app.speedtest

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.math.round

/**
 * 下载速度测试：单连接在测试时长内循环拉取，按总字节数 / 实际耗时计算。
 */
class DownloadTest {

    companion object {
        // 走 http 以避开部分网络对 SNI 的阻断
        private const val DOWNLOAD_URL = "http://speed.cloudflare.com/__down?bytes=50000000"
        private const val HOST_NAME = "speed.cloudflare.com"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        private val baseClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()

        private fun createClientForIp(ip: String): OkHttpClient {
            return baseClient.newBuilder()
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        if (hostname == HOST_NAME) {
                            return try {
                                listOf(InetAddress.getByName(ip))
                            } catch (e: Exception) {
                                emptyList()
                            }
                        }
                        return Dns.SYSTEM.lookup(hostname)
                    }
                })
                .build()
        }

        /**
         * @param shouldStop 返回 true 时立即结束测速，已下载部分仍参与计算
         * @return 下载速度 (MB/s)，失败返回 0.0
         */
        suspend fun testDownloadSpeed(
            ip: String,
            testDurationMs: Long = 10000,
            shouldStop: () -> Boolean = { false }
        ): Double = withContext(Dispatchers.IO) {
            val client = createClientForIp(ip)

            var downloadedBytes = 0L
            val downloadStartTime = System.currentTimeMillis()
            val deadline = downloadStartTime + testDurationMs

            fun keepGoing() = System.currentTimeMillis() < deadline && !shouldStop()

            try {
                while (keepGoing()) {
                    val request = Request.Builder()
                        .url(DOWNLOAD_URL)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "*/*")
                        .header("Connection", "close")
                        .build()

                    val finished = client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use true
                        val inputStream = response.body?.byteStream() ?: return@use true
                        val buffer = ByteArray(131072)
                        while (keepGoing()) {
                            val bytesRead = inputStream.read(buffer)
                            if (bytesRead == -1) break
                            downloadedBytes += bytesRead
                        }
                        false
                    }
                    if (finished) break
                }
            } catch (e: Exception) {
                // 超时或中断时保留已下载的字节数
            }

            val actualElapsedMs = System.currentTimeMillis() - downloadStartTime
            if (actualElapsedMs > 0 && downloadedBytes > 0) {
                val speedMBps = (downloadedBytes * 1000.0) / actualElapsedMs / (1024 * 1024)
                round(speedMBps * 100) / 100
            } else {
                0.0
            }
        }
    }
}
