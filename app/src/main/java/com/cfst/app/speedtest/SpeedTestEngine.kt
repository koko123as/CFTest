package com.cfst.app.speedtest

import com.cfst.app.model.SpeedTestResult
import com.cfst.app.utils.IpRangeParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speed test engine.
 */
class SpeedTestEngine {

    /**
     * Test configuration.
     */
    data class TestConfig(
        val testCount: Int = 100,
        val pingCount: Int = 4,
        val pingTimeout: Int = 1000,
        val downloadTest: Boolean = true,
        val downloadDuration: Long = 10000,
        val speedLimit: Double = 0.0,
        val latencyLimit: Double = 0.0,
        val port: Int = 443,
        val pingOnly: Boolean = false,
        val downloadTestCount: Int = 20,
        // 并发下载会互相分摊带宽，默认与原版 CFST 一致逐个测速
        val maxConcurrentDownloads: Int = 1,
        val maxConcurrentPings: Int = 8,
        val enableTargetProbe: Boolean = false,
        val targetDomain: String = "",
        val targetWsPath: String = ""
    )

    /**
     * Test progress.
     */
    data class TestProgress(
        val current: Int,
        val total: Int,
        val currentIp: String,
        val status: String
    )

    private val isRunning = AtomicBoolean(false)
    private val shouldStop = AtomicBoolean(false)

    suspend fun startTest(
        ipRanges: List<IpRangeParser.IpRange>,
        config: TestConfig,
        onProgress: (TestProgress) -> Unit,
        onResult: (SpeedTestResult) -> Unit,
        onComplete: (List<SpeedTestResult>) -> Unit
    ) {
        if (isRunning.getAndSet(true)) {
            return
        }

        shouldStop.set(false)
        val results = mutableListOf<SpeedTestResult>()
        val emitLock = Any()
        fun emit(result: SpeedTestResult) {
            synchronized(emitLock) {
                results.add(result)
                onResult(result)
            }
        }

        try {
            withContext(Dispatchers.IO) {
                val candidateIps = collectCandidateIps(ipRanges, config.testCount)
                val reachableCount = AtomicInteger(0)
                val pingResults = pingCandidates(candidateIps, config, reachableCount, onProgress)

                if (candidateIps.isNotEmpty() && reachableCount.get() == 0 && !shouldStop.get()) {
                    throw java.io.IOException(
                        "网络不可达：${candidateIps.size} 个 IP 的 Ping 测试全部失败，可能是 IPv6 网络未启用或不支持"
                    )
                }

                val qualifiedPingResults = probeTargets(pingResults, config, onProgress)

                if (config.pingOnly) {
                    val traceSemaphore = Semaphore(config.maxConcurrentPings.coerceAtLeast(1))
                    coroutineScope {
                        qualifiedPingResults.map { (ip, pingResult) ->
                            async {
                                if (shouldStop.get()) return@async
                                val regionCode = traceSemaphore.withPermit {
                                    CloudflareTrace.getRegionCode(ip)
                                }
                                emit(buildResult(ip, pingResult, 0.0, regionCode))
                            }
                        }.awaitAll()
                    }
                    return@withContext
                }

                val sortedPingResults = qualifiedPingResults
                    .sortedWith(compareBy({ it.second.packetLoss }, { it.second.avgLatency }))
                    .take(config.downloadTestCount)

                val totalDownloads = sortedPingResults.size
                val downloadSemaphore = Semaphore(config.maxConcurrentDownloads.coerceAtLeast(1))
                val completedDownloads = AtomicInteger(0)
                val stage = if (config.downloadTest) "正在下载测速" else "正在获取机房信息"

                coroutineScope {
                    sortedPingResults.map { (ip, pingResult) ->
                        async {
                            if (shouldStop.get()) return@async

                            val regionCodeDeferred = async {
                                CloudflareTrace.getRegionCode(ip)
                            }

                            downloadSemaphore.withPermit {
                                if (shouldStop.get()) {
                                    regionCodeDeferred.cancel()
                                    return@withPermit
                                }

                                onProgress(
                                    TestProgress(
                                        current = completedDownloads.get() + 1,
                                        total = totalDownloads,
                                        currentIp = ip,
                                        status = "$stage (${completedDownloads.get() + 1}/$totalDownloads)..."
                                    )
                                )

                                val downloadSpeed = if (config.downloadTest) {
                                    DownloadTest.testDownloadSpeed(
                                        ip = ip,
                                        testDurationMs = config.downloadDuration,
                                        shouldStop = { shouldStop.get() }
                                    )
                                } else {
                                    0.0
                                }
                                completedDownloads.incrementAndGet()

                                if (config.speedLimit > 0 && downloadSpeed < config.speedLimit) {
                                    regionCodeDeferred.cancel()
                                    return@withPermit
                                }

                                emit(buildResult(ip, pingResult, downloadSpeed, regionCodeDeferred.await()))
                            }
                        }
                    }.awaitAll()
                }
            }
        } finally {
            isRunning.set(false)
            onComplete(synchronized(emitLock) { results.sorted() })
        }
    }

    fun stopTest() {
        shouldStop.set(true)
    }

    fun isRunning(): Boolean = isRunning.get()

    private fun buildResult(
        ip: String,
        pingResult: TcpPingTest.PingResult,
        downloadSpeed: Double,
        regionCode: String
    ) = SpeedTestResult(
        ipAddress = ip,
        packetsSent = pingResult.sent,
        packetsReceived = pingResult.received,
        packetLoss = pingResult.packetLoss,
        avgLatency = pingResult.avgLatency,
        downloadSpeed = downloadSpeed,
        regionCode = regionCode
    )

    private fun collectCandidateIps(
        ipRanges: List<IpRangeParser.IpRange>,
        targetCount: Int
    ): List<String> {
        val random = Random()
        val candidateIps = LinkedHashSet<String>()
        var failedAttempts = 0
        val maxFailedAttempts = (targetCount * 20).coerceAtLeast(100)

        while (
            candidateIps.size < targetCount &&
            !shouldStop.get() &&
            failedAttempts < maxFailedAttempts
        ) {
            val ip = IpRangeParser.getRandomIpFromRanges(ipRanges, random)
            if (ip == null || !candidateIps.add(ip)) {
                failedAttempts++
            }
        }

        return candidateIps.toList()
    }

    private suspend fun pingCandidates(
        candidateIps: List<String>,
        config: TestConfig,
        reachableCount: AtomicInteger,
        onProgress: (TestProgress) -> Unit
    ): List<Pair<String, TcpPingTest.PingResult>> {
        if (candidateIps.isEmpty()) {
            return emptyList()
        }

        val pingSemaphore = Semaphore(config.maxConcurrentPings.coerceAtLeast(1))
        val completedPings = AtomicInteger(0)

        return coroutineScope {
            candidateIps.map { ip ->
                async {
                    if (shouldStop.get()) return@async null

                    pingSemaphore.withPermit {
                        if (shouldStop.get()) return@withPermit null

                        val pingResult = TcpPingTest.ping(
                            ip = ip,
                            port = config.port,
                            count = config.pingCount,
                            timeoutMs = config.pingTimeout
                        )

                        val done = completedPings.incrementAndGet()
                        onProgress(
                            TestProgress(
                                current = done,
                                total = candidateIps.size,
                                currentIp = ip,
                                status = "正在 Ping 测试 ($done/${candidateIps.size})..."
                            )
                        )

                        if (pingResult.received == 0) {
                            return@withPermit null
                        }
                        reachableCount.incrementAndGet()

                        if (config.latencyLimit > 0 && pingResult.avgLatency > config.latencyLimit) {
                            return@withPermit null
                        }

                        ip to pingResult
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun probeTargets(
        pingResults: List<Pair<String, TcpPingTest.PingResult>>,
        config: TestConfig,
        onProgress: (TestProgress) -> Unit
    ): List<Pair<String, TcpPingTest.PingResult>> {
        if (!config.enableTargetProbe || config.targetDomain.isBlank() || pingResults.isEmpty()) {
            return pingResults
        }

        val cleanedDomain = DomainProber.cleanDomain(config.targetDomain)
        val totalProbes = pingResults.size
        val probeCompleted = AtomicInteger(0)
        val isWs = config.targetWsPath.isNotBlank()
        val probeLabel = if (isWs) "专属通道穿透校验" else "自定义域名连通性校验"

        onProgress(
            TestProgress(
                current = 0,
                total = totalProbes,
                currentIp = cleanedDomain,
                status = "正在执行 $probeLabel (0/$totalProbes)..."
            )
        )

        val probeSemaphore = Semaphore(config.maxConcurrentPings.coerceAtLeast(1))
        return coroutineScope {
            pingResults.map { pair ->
                async {
                    if (shouldStop.get()) return@async null
                    probeSemaphore.withPermit {
                        if (shouldStop.get()) return@withPermit null
                        val isOk = if (isWs) {
                            DomainProber.probeWebSocket(pair.first, cleanedDomain, config.targetWsPath)
                        } else {
                            DomainProber.probeDomain(pair.first, cleanedDomain)
                        }
                        val done = probeCompleted.incrementAndGet()
                        onProgress(
                            TestProgress(
                                current = done,
                                total = totalProbes,
                                currentIp = pair.first,
                                status = "正在执行 $probeLabel ($done/$totalProbes)..."
                            )
                        )
                        if (isOk) pair else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }
}
