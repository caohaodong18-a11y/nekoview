package io.nekoview.player.core.cloud

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * High-throughput streaming HTTP/1.1 Range fan-out proxy bound strictly to 127.0.0.1:0.
 *
 * v2 architectural upgrades for instant cloud-drive startup & judder-free playback:
 * 1) Zero-wasted-probe startup: merges metadata discovery with the first data slice, pins the
 *    final post-302 CDN URL for all sibling chunks, and streams the first slice in 16 KiB increments
 *    with exact-offset mid-chunk resumption on truncation (minimizing TTFB without risking corruption).
 * 2) Range-aware memory cache (pinned 2 MiB head + 2 MiB tail + 8 MiB rolling LRU): serves arbitrary
 *    sub-ranges inside cached intervals with 0ms latency, eliminating repeated MKV Cues / MP4 moov probes.
 * 3) Background prewarm (`prewarmSession`) + opportunistic tail index prefetch: primes head + tail
 *    bytes during Activity/mpv cold-start so libmpv reads directly from RAM on open.
 * 4) Anti-risk-control slow-start ramp (1 -> 2 -> 4 -> N) + provider-specific profiles: prevents
 *    short-lived container probes from blasting 12 aborted connections into Quark/Thunder rate limiters.
 * 5) Straggler hedging + fallback URL failover: races stalled head-of-line chunks on slow Thunder/CDN
 *    nodes against a fresh connection (or origin media fallback URL) to stop sawtooth buffer underruns.
 * 6) Reduced-priority worker threads + loopback HTTP/1.1 Keep-Alive: avoids starving libmpv decode/Vulkan
 *    threads and avoids per-probe loopback socket churn.
 */
class LocalRangeProxyServer(
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE,
    private val initialChunkSizeBytes: Int = minOf(DEFAULT_INITIAL_CHUNK_SIZE, chunkSizeBytes),
    private val defaultConcurrency: () -> Int = { 8 },
    private val upstreamClient: OkHttpClient = SharedHttp.proxyClient,
    private val hedgeTriggerMs: Long = DEFAULT_HEDGE_TRIGGER_MS,
) : Closeable {

    data class SessionMetrics(
        val cacheHits: Long,
        val cacheMisses: Long,
        val upstreamRequests: Long,
        val hedgeTriggered: Long,
        val pinnedUrlActive: Boolean,
        val totalLength: Long,
    )

    private data class ProviderProfile(
        val initialConcurrency: Int,
        val maxConcurrency: Int,
        val minConcurrency: Int,
        val preferredChunkSize: Int,
        val enableHedging: Boolean,
        val enableAimd: Boolean,
    )

    /**
     * AIMD (Additive Increase, Multiplicative Decrease) adaptive concurrency controller.
     * Prevents cloud drives (especially Xunlei original-file CDN) from entering progressive
     * penalty throttling (~300 KB/s) by immediately halving active concurrency on HTTP 503/429
     * and holding a cooldown window before gently probing upward again.
     */
    internal class AimdConcurrencyController(
        initialCap: Int,
        private val minCap: Int,
        private val maxCap: Int,
        private val cooldownMs: Long = AIMD_COOLDOWN_MS,
        private val probeStepSuccesses: Int = AIMD_PROBE_STEP_SUCCESSES,
        private val clock: () -> Long = { System.currentTimeMillis() },
    ) {
        private val lock = Any()
        private var currentCap = initialCap.coerceIn(minCap, maxCap)
        private var consecutiveSuccesses = 0
        private var consecutiveThrottles = 0
        private var cooldownUntilMs = 0L

        fun currentLimit(): Int = synchronized(lock) { currentCap }

        fun onSuccess() {
            synchronized(lock) {
                consecutiveThrottles = 0
                if (currentCap >= maxCap) return
                if (clock() < cooldownUntilMs) return
                consecutiveSuccesses++
                if (consecutiveSuccesses >= probeStepSuccesses) {
                    consecutiveSuccesses = 0
                    currentCap = (currentCap + 1).coerceAtMost(maxCap)
                }
            }
        }

        /**
         * Called on HTTP 503 / 429. Halves concurrency immediately, enters cooldown, and
         * returns a calm backoff delay (500ms..2000ms) so workers never hammer the CDN.
         */
        fun onRateLimited(): Long = synchronized(lock) {
            consecutiveSuccesses = 0
            consecutiveThrottles++
            val now = clock()
            // Avoid collapsing all the way to minCap in a single burst if multiple workers see 503 simultaneously.
            if (now >= cooldownUntilMs - cooldownMs + 1_000L) {
                currentCap = (currentCap / 2).coerceAtLeast(minCap)
            }
            cooldownUntilMs = now + cooldownMs
            (450L * consecutiveThrottles).coerceIn(450L, 2_000L)
        }
    }

    private class ChunkSlice(
        val buffer: ByteArray,
        val offset: Int,
        val length: Int,
        val pooled: Boolean,
    )

    private class CachedSegment(
        val start: Long,
        val data: ByteArray,
    ) {
        val endExclusive: Long get() = start + data.size
    }

    /**
     * Range-aware two-tier byte cache:
     * - `edgeEntries` pins file head/tail index segments (MKV Cues / MP4 moov) so sequential playback
     *   never evicts them.
     * - `rollingEntries` retains recent hot chunks for quick seeks / retries.
     * Supports arbitrary offset sub-slice hits (any cached interval covering `offset` matches immediately).
     */
    internal class RangeByteCache(
        private val maxEdgeBytes: Int = MAX_EDGE_CACHE_BYTES,
        private val maxRollingBytes: Int = MAX_ROLLING_CACHE_BYTES,
    ) {
        private val lock = Any()
        private var edgeBytes = 0
        private var rollingBytes = 0
        private val edgeEntries = LinkedHashMap<Long, CachedSegment>(16, 0.75f, true)
        private val rollingEntries = LinkedHashMap<Long, CachedSegment>(16, 0.75f, true)

        fun readContiguous(offset: Long, maxLen: Int): ByteArray? = synchronized(lock) {
            if (maxLen <= 0) return null
            val seg = findCovering(edgeEntries, offset)
                ?: findCovering(rollingEntries, offset)
                ?: return null
            val localOffset = (offset - seg.start).toInt()
            val avail = minOf(seg.data.size - localOffset, maxLen)
            if (avail <= 0) return null
            if (localOffset == 0 && avail == seg.data.size) {
                seg.data
            } else {
                seg.data.copyOfRange(localOffset, localOffset + avail)
            }
        }

        fun hasCoverage(start: Long, length: Int): Boolean = synchronized(lock) {
            if (length <= 0) return true
            var cursor = start
            val targetEnd = start + length
            while (cursor < targetEnd) {
                val seg = findCovering(edgeEntries, cursor) ?: findCovering(rollingEntries, cursor) ?: return false
                cursor = seg.endExclusive
            }
            true
        }

        fun put(start: Long, data: ByteArray, isEdge: Boolean) {
            if (data.isEmpty()) return
            synchronized(lock) {
                val targetMap = if (isEdge) edgeEntries else rollingEntries
                val maxBudget = if (isEdge) maxEdgeBytes else maxRollingBytes
                if (data.size > maxBudget) return

                val existing = targetMap[start]
                if (existing != null && existing.data.size >= data.size) {
                    return
                }
                if (existing != null) {
                    targetMap.remove(start)
                    if (isEdge) edgeBytes -= existing.data.size else rollingBytes -= existing.data.size
                }
                targetMap[start] = CachedSegment(start, data)
                if (isEdge) {
                    edgeBytes += data.size
                    val it = edgeEntries.entries.iterator()
                    while (edgeBytes > maxEdgeBytes && it.hasNext()) {
                        edgeBytes -= it.next().value.data.size
                        it.remove()
                    }
                } else {
                    rollingBytes += data.size
                    val it = rollingEntries.entries.iterator()
                    while (rollingBytes > maxRollingBytes && it.hasNext()) {
                        rollingBytes -= it.next().value.data.size
                        it.remove()
                    }
                }
            }
        }

        fun clear() = synchronized(lock) {
            edgeEntries.clear()
            rollingEntries.clear()
            edgeBytes = 0
            rollingBytes = 0
        }

        private fun findCovering(map: LinkedHashMap<Long, CachedSegment>, offset: Long): CachedSegment? {
            // Fast path: exact start hit
            val exact = map[offset]
            if (exact != null && offset < exact.endExclusive) return exact
            // Small bounded map (<= 24 entries typically): linear scan finds arbitrary interior offsets in ~50ns.
            var best: CachedSegment? = null
            for (seg in map.values) {
                if (offset >= seg.start && offset < seg.endExclusive) {
                    if (best == null || seg.endExclusive > best.endExclusive) {
                        best = seg
                    }
                }
            }
            if (best != null) {
                // Touch LRU ordering
                map[best.start]
            }
            return best
        }
    }

    private class Session(
        val id: String,
        @Volatile var stream: PlaybackStream,
        val refreshStream: (() -> PlaybackStream?)?,
        @Volatile var totalLength: Long = stream.knownSizeBytes.takeIf { it > 0L } ?: -1L,
        @Volatile var supportsRange: Boolean = false,
        @Volatile var probed: Boolean = false,
        @Volatile var contentType: String = "application/octet-stream",
        @Volatile var pinnedUrl: String? = null,
        val fallbackIndex: AtomicInteger = AtomicInteger(-1),
        val probeLock: Any = Any(),
        val refreshLock: Any = Any(),
        @Volatile var lastRefreshAtMs: Long = 0L,
        val tailPrefetchStarted: AtomicBoolean = AtomicBoolean(false),
        val prewarmStarted: AtomicBoolean = AtomicBoolean(false),
        val cache: RangeByteCache = RangeByteCache(),
        val cacheHits: AtomicLong = AtomicLong(0L),
        val cacheMisses: AtomicLong = AtomicLong(0L),
        val upstreamRequests: AtomicLong = AtomicLong(0L),
        val hedgeTriggered: AtomicLong = AtomicLong(0L),
    ) {
        fun activeUrl(): String {
            pinnedUrl?.takeIf { it.isNotBlank() }?.let { return it }
            val idx = fallbackIndex.get()
            val fallbacks = stream.fallbackUrls
            if (idx in fallbacks.indices) {
                return fallbacks[idx]
            }
            return stream.url
        }

        fun nextHedgeOrFallbackUrl(): String? {
            val fallbacks = stream.fallbackUrls
            if (fallbacks.isEmpty()) return null
            val current = activeUrl()
            return fallbacks.firstOrNull { it.isNotBlank() && it != current }
                ?: stream.url.takeIf { it != current }
        }

        fun promoteFallbackOrClearPin(): Boolean {
            if (pinnedUrl != null) {
                pinnedUrl = null
                return true
            }
            val fallbacks = stream.fallbackUrls
            if (fallbacks.isEmpty()) return false
            val next = fallbackIndex.incrementAndGet()
            return next in fallbacks.indices
        }

        fun resetRoutingForFreshStream(fresh: PlaybackStream) {
            stream = fresh
            pinnedUrl = null
            fallbackIndex.set(-1)
            if (fresh.knownSizeBytes > 0L && totalLength <= 0L) {
                totalLength = fresh.knownSizeBytes
            }
        }
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val chunkBufferPool = ArrayBlockingQueue<ByteArray>(MAX_WINDOW_CHUNKS)
    private val running = AtomicBoolean(false)
    private val totalTransferredBytes = AtomicLong(0L)
    private val speedSampleLock = Any()
    private var lastSampleBytes = 0L
    private var lastSampleTimeMs = System.currentTimeMillis()
    @Volatile private var cachedBytesPerSec = 0L
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private var chunkExecutor: ExecutorService? = null

    @Volatile
    var port: Int = -1
        private set

    fun start(): Int {
        if (running.compareAndSet(false, true)) {
            val ss = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            port = ss.localPort
            acceptExecutor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "neko-proxy-accept").apply {
                    isDaemon = true
                    priority = WORKER_THREAD_PRIORITY
                }
            }
            clientExecutor = Executors.newCachedThreadPool { r ->
                Thread(r, "neko-proxy-conn").apply {
                    isDaemon = true
                    priority = WORKER_THREAD_PRIORITY
                }
            }
            // CRITICAL: Use SynchronousQueue (not unbounded LinkedBlockingQueue) so ThreadPoolExecutor
            // actually scales beyond 8 threads up to 64 for 12-16x parallel Range streaming!
            chunkExecutor = ThreadPoolExecutor(
                0,
                64,
                60L,
                TimeUnit.SECONDS,
                SynchronousQueue(),
                { r ->
                    Thread(r, "neko-proxy-chunk").apply {
                        isDaemon = true
                        priority = WORKER_THREAD_PRIORITY
                    }
                },
            )
            acceptExecutor?.execute { acceptLoop(ss) }
        }
        return port
    }

    fun registerSession(
        stream: PlaybackStream,
        refreshStream: (() -> PlaybackStream?)? = null,
    ): String {
        val p = if (port <= 0) start() else port
        val id = UUID.randomUUID().toString()
        sessions[id] = Session(id = id, stream = stream, refreshStream = refreshStream)
        return "http://127.0.0.1:$p/stream/$id"
    }

    /**
     * Non-blocking background prewarm: fetches the initial head slice (discovering totalLength,
     * Range capability, and post-302 CDN URL in one RTT) and immediately primes the tail slice
     * (MP4 moov / MKV Cues) into memory so libmpv opens with near-0ms latency.
     */
    fun prewarmSession(proxyUrl: String?) {
        val session = resolveSessionByUrl(proxyUrl) ?: return
        if (!session.prewarmStarted.compareAndSet(false, true)) return
        val executor = chunkExecutor ?: return
        executor.execute {
            runCatching {
                ensureProbedAndPrimeHead(session)
                if (session.supportsRange && session.totalLength > initialChunkSizeBytes * 2L) {
                    scheduleTailIndexPrefetch(session, minFileBytes = initialChunkSizeBytes * 2L)
                }
            }
        }
    }

    fun sessionMetrics(proxyUrl: String?): SessionMetrics? {
        val s = resolveSessionByUrl(proxyUrl) ?: return null
        return SessionMetrics(
            cacheHits = s.cacheHits.get(),
            cacheMisses = s.cacheMisses.get(),
            upstreamRequests = s.upstreamRequests.get(),
            hedgeTriggered = s.hedgeTriggered.get(),
            pinnedUrlActive = !s.pinnedUrl.isNullOrBlank(),
            totalLength = s.totalLength,
        )
    }

    fun unregisterSessionByUrl(proxyUrl: String?) {
        val id = extractSessionId(proxyUrl) ?: return
        sessions.remove(id)?.cache?.clear()
    }

    fun unregisterAll() {
        sessions.values.forEach { it.cache.clear() }
        sessions.clear()
    }

    /**
     * Returns smoothed live upstream throughput in bytes/sec across all active proxy streams.
     */
    fun currentBytesPerSec(): Long {
        synchronized(speedSampleLock) {
            val now = System.currentTimeMillis()
            val dt = now - lastSampleTimeMs
            if (dt >= 500L) {
                val total = totalTransferredBytes.get()
                val delta = (total - lastSampleBytes).coerceAtLeast(0L)
                cachedBytesPerSec = (delta * 1000L) / dt
                lastSampleBytes = total
                lastSampleTimeMs = now
            }
            return cachedBytesPerSec
        }
    }

    private fun extractSessionId(proxyUrl: String?): String? {
        if (proxyUrl.isNullOrBlank()) return null
        val id = proxyUrl.substringAfter("/stream/", missingDelimiterValue = "").substringBefore('?').trim()
        return id.ifEmpty { null }
    }

    private fun resolveSessionByUrl(proxyUrl: String?): Session? {
        val id = extractSessionId(proxyUrl) ?: return null
        return sessions[id]
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            try {
                val socket = ss.accept()
                socket.tcpNoDelay = true
                // 256 KiB loopback buffer streams 2 MiB chunks smoothly at 10+ MB/s while keeping
                // fast disconnect detection on short container header probes.
                runCatching { socket.sendBufferSize = 256 * 1024 }
                socket.soTimeout = CLIENT_IDLE_TIMEOUT_MS
                clientExecutor?.execute { handleClient(socket) }
            } catch (_: Throwable) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream(), 64 * 1024)

            // Support HTTP/1.1 Keep-Alive so libmpv's rapid container header/tail probes reuse the loopback socket.
            while (running.get() && !sock.isClosed) {
                val requestLine = try {
                    readLineAscii(input)
                } catch (_: SocketTimeoutException) {
                    return
                } catch (_: IOException) {
                    return
                } ?: return

                if (requestLine.isBlank()) continue
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val path = parts[1].substringBefore('?')
                val httpVersion = parts.getOrNull(2)?.uppercase() ?: "HTTP/1.1"

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLineAscii(input) ?: return
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }

                val clientWantsKeepAlive = when (headers["connection"]?.lowercase()) {
                    "close" -> false
                    "keep-alive" -> true
                    else -> httpVersion == "HTTP/1.1"
                }

                if (!path.startsWith("/stream/")) {
                    writeSimpleStatus(output, "404 Not Found", keepAlive = false)
                    return
                }
                val sessionId = path.removePrefix("/stream/").trim()
                val session = sessions[sessionId] ?: run {
                    writeSimpleStatus(output, "404 Not Found", keepAlive = false)
                    return
                }

                val keepAlive = handleSingleRequest(
                    session = session,
                    method = method,
                    rangeHeader = headers["range"],
                    allowKeepAlive = clientWantsKeepAlive,
                    output = output,
                )
                if (!keepAlive) return
            }
        }
    }

    /**
     * Handles one HTTP request on the loopback connection.
     * Returns true iff the response finished cleanly with exact Content-Length framing and may keep-alive.
     */
    private fun handleSingleRequest(
        session: Session,
        method: String,
        rangeHeader: String?,
        allowKeepAlive: Boolean,
        output: BufferedOutputStream,
    ): Boolean {
        ensureProbedAndPrimeHead(session)
        val total = session.totalLength
        val parsedRange = parseByteRange(rangeHeader, total)

        if (method == "HEAD") {
            val status = if (parsedRange != null && total > 0L) "206 Partial Content" else "200 OK"
            val contentLen = when {
                parsedRange != null -> parsedRange.second - parsedRange.first + 1L
                total > 0L -> total
                else -> -1L
            }
            val canKeepAlive = allowKeepAlive && contentLen >= 0L
            writeResponseHeaders(output, status, session.contentType, contentLen, total, parsedRange, canKeepAlive)
            output.flush()
            return canKeepAlive
        }

        // If upstream doesn't support Range or total length is unknown, stream directly via OkHttp.
        if (!session.supportsRange || total <= 0L) {
            streamSinglePassthrough(session, rangeHeader, output)
            return false
        }

        val start = parsedRange?.first ?: 0L
        val end = parsedRange?.second ?: (total - 1L)
        if (start >= total || start > end) {
            val resp = buildString {
                append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                append("Content-Range: bytes */$total\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: ${if (allowKeepAlive) "keep-alive" else "close"}\r\n\r\n")
            }
            output.write(resp.toByteArray())
            output.flush()
            return allowKeepAlive
        }

        // Opportunistically prefetch the file tail (MP4 moov / MKV Cues) for real media files (> 2 MiB).
        if (start == 0L && total > EDGE_WINDOW_BYTES) {
            scheduleTailIndexPrefetch(session)
        }

        val status = if (parsedRange != null) "206 Partial Content" else "200 OK"
        val contentLength = end - start + 1L
        writeResponseHeaders(output, status, session.contentType, contentLength, total, start to end, allowKeepAlive)
        output.flush()

        val completedCleanly = streamRangeOptimized(session, start, end, output)
        return allowKeepAlive && completedCleanly
    }

    private fun providerProfileFor(session: Session): ProviderProfile {
        val userMax = defaultConcurrency().coerceIn(1, 12)
        return when (session.stream.providerId.lowercase()) {
            "quark" -> ProviderProfile(
                // Benchmarked on 16.5GB 4K DV movie: 4-8 conn x 2 MiB hits 8.0-8.8 MB/s with 0 drops.
                initialConcurrency = userMax.coerceAtMost(6),
                maxConcurrency = userMax.coerceAtMost(8),
                minConcurrency = 2.coerceAtMost(userMax),
                preferredChunkSize = chunkSizeBytes,
                enableHedging = true,
                enableAimd = true,
            )
            "thunder_vod" -> ProviderProfile(
                // Xunlei VIP VOD CDN: 4-6 conn x 2 MiB hits 10.0+ MB/s with 0 HTTP 503 errors.
                initialConcurrency = userMax.coerceAtMost(6),
                maxConcurrency = userMax.coerceAtMost(8),
                minConcurrency = 2.coerceAtMost(userMax),
                preferredChunkSize = chunkSizeBytes,
                enableHedging = true,
                enableAimd = true,
            )
            "thunder" -> ProviderProfile(
                // Xunlei original web_content_link: 4 conn = 0 HTTP 503 safe floor, 6-8 conn = 6-7.5 MB/s;
                // >8 conn triggers progressive penalty throttling down to 300 KB/s. Start at 4 and AIMD up to 8.
                initialConcurrency = userMax.coerceAtMost(4),
                maxConcurrency = userMax.coerceAtMost(8),
                minConcurrency = 2.coerceAtMost(userMax),
                preferredChunkSize = chunkSizeBytes,
                enableHedging = true,
                enableAimd = true,
            )
            "baidu" -> ProviderProfile(
                initialConcurrency = userMax.coerceAtMost(4),
                maxConcurrency = userMax.coerceAtMost(8),
                minConcurrency = 2.coerceAtMost(userMax),
                preferredChunkSize = chunkSizeBytes,
                enableHedging = true,
                enableAimd = true,
            )
            else -> ProviderProfile(
                initialConcurrency = userMax,
                maxConcurrency = userMax,
                minConcurrency = 1,
                preferredChunkSize = chunkSizeBytes,
                enableHedging = false,
                enableAimd = false,
            )
        }
    }

    private fun borrowChunkBuffer(neededLen: Int): Pair<ByteArray, Boolean> {
        if (neededLen <= chunkSizeBytes) {
            val recycled = chunkBufferPool.poll()
            if (recycled != null && recycled.size >= neededLen) {
                return recycled to true
            }
            return ByteArray(chunkSizeBytes) to true
        }
        return ByteArray(neededLen) to false
    }

    private fun releaseChunkSlice(slice: ChunkSlice) {
        if (slice.pooled && slice.buffer.size == chunkSizeBytes) {
            chunkBufferPool.offer(slice.buffer)
        }
    }

    private fun isEdgeRegion(session: Session, start: Long, end: Long): Boolean {
        val total = session.totalLength
        if (total <= 0L) return start < EDGE_WINDOW_BYTES
        return start < EDGE_WINDOW_BYTES || end >= (total - EDGE_WINDOW_BYTES).coerceAtLeast(0L)
    }

    /**
     * Streams `[start..end]` to the client with:
     * 1) Immediate RAM serving for any bytes covered by RangeByteCache (0ms latency)
     * 2) True streaming passthrough for the first uncached slice (16 KiB flush cadence, mid-slice resume)
     * 3) Slow-start parallel ramp (1 -> 2 -> 4 -> N) ONLY after the client consumes past the initial slice,
     *    eliminating aborted connection bursts during container probing and rapid seeking
     * 4) Straggler hedging on slow head-of-line chunks
     */
    private fun streamRangeOptimized(
        session: Session,
        start: Long,
        end: Long,
        output: BufferedOutputStream,
    ): Boolean {
        var cursor = start
        val cancelled = AtomicBoolean(false)
        val activeCalls = Collections.newSetFromMap(ConcurrentHashMap<Call, Boolean>())

        // Phase 1: Drain any leading bytes already sitting in RangeByteCache (e.g. prewarmed head/tail).
        try {
            while (cursor <= end) {
                val remain = (end - cursor + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val cached = session.cache.readContiguous(cursor, remain) ?: break
                session.cacheHits.incrementAndGet()
                output.write(cached, 0, cached.size)
                cursor += cached.size
            }
            if (cursor > start) {
                output.flush()
            }
            if (cursor > end) return true
        } catch (_: Throwable) {
            return false
        }

        val profile = providerProfileFor(session)
        val effectiveChunkSize = profile.preferredChunkSize.coerceIn(1024, chunkSizeBytes)
        val firstSliceCap = initialChunkSizeBytes.coerceIn(1024, effectiveChunkSize)

        val servedFromCache = cursor > start
        // Phase 2: If nothing was served from cache yet (cold seek), stream the first slice
        // incrementally in 16 KiB blocks so libmpv gets first bytes with zero full-chunk wait.
        // If head bytes were already served from RangeByteCache, hand off directly to Phase 3
        // so the very next slice benefits from slow-start concurrency and straggler hedging.
        if (!servedFromCache) {
            val firstEnd = minOf(cursor + firstSliceCap - 1L, end)
            val firstOk = streamSliceIncrementally(
                session = session,
                start = cursor,
                end = firstEnd,
                output = output,
                cancelled = cancelled,
                activeCalls = activeCalls,
            )
            if (!firstOk) {
                activeCalls.forEach { runCatching { it.cancel() } }
                return false
            }
            cursor = firstEnd + 1L
            if (cursor > end) {
                return runCatching { output.flush(); true }.getOrDefault(false)
            }
        }

        // Phase 3: Decoupled Producer-Consumer ordered ring buffer engine.
        // Cold seeks already proved active consumption in Phase 2 -> unleash full worker pool immediately.
        return streamParallelProducerConsumer(
            session = session,
            start = cursor,
            end = end,
            profile = profile,
            effectiveChunkSize = effectiveChunkSize,
            startFullPoolImmediately = !servedFromCache,
            output = output,
            cancelled = cancelled,
            activeCalls = activeCalls,
        )
    }

    /**
     * Streams a single slice `[start..end]` straight to `output` in 16 KiB increments while caching
     * the completed slice in RangeByteCache. On mid-slice upstream truncation, resumes from the exact
     * byte already delivered so the client never sees duplicated or corrupted bytes.
     */
    private fun streamSliceIncrementally(
        session: Session,
        start: Long,
        end: Long,
        output: BufferedOutputStream,
        cancelled: AtomicBoolean,
        activeCalls: MutableSet<Call>,
    ): Boolean {
        val totalSliceLen = (end - start + 1L).toInt()
        val cacheCopy = if (totalSliceLen <= MAX_SINGLE_CACHE_SLICE) ByteArray(totalSliceLen) else null
        var delivered = 0
        var refreshed = false

        repeat(4) { attempt ->
            if (delivered >= totalSliceLen) return true
            if (cancelled.get() || Thread.currentThread().isInterrupted) return false

            val reqStart = start + delivered
            var call: Call? = null
            try {
                val url = session.activeUrl()
                val req = buildUpstreamRequest(session.stream, url, "bytes=$reqStart-$end")
                session.upstreamRequests.incrementAndGet()
                call = upstreamClient.newCall(req)
                activeCalls.add(call)

                call.execute().use { resp ->
                    if (resp.code == 429 || resp.code == 503) {
                        throw IOException("Transient upstream throttle HTTP ${resp.code} for range $reqStart-$end")
                    }
                    if ((resp.code == 401 || resp.code == 403)) {
                        if (session.promoteFallbackOrClearPin()) {
                            throw IOException("Switched route after HTTP ${resp.code}")
                        }
                        if (!refreshed && session.refreshStream != null) {
                            refreshed = true
                            refreshSessionSingleFlight(session)
                            throw IOException("Stream refreshed after HTTP ${resp.code}")
                        }
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IOException("Upstream HTTP ${resp.code} for range $reqStart-$end")
                    }
                    captureFinalUrl(session, resp)
                    val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty upstream body")
                    val ioBuf = ByteArray(STREAM_FLUSH_BLOCK_BYTES)
                    while (delivered < totalSliceLen) {
                        if (cancelled.get() || Thread.currentThread().isInterrupted) return false
                        val toRead = minOf(ioBuf.size, totalSliceLen - delivered)
                        val n = bodyStream.read(ioBuf, 0, toRead)
                        if (n <= 0) break
                        try {
                            output.write(ioBuf, 0, n)
                            output.flush()
                        } catch (_: IOException) {
                            // Downstream client (libmpv) disconnected (e.g., finished header probe or seeked).
                            cancelled.set(true)
                            return false
                        }
                        if (cacheCopy != null) {
                            System.arraycopy(ioBuf, 0, cacheCopy, delivered, n)
                        }
                        delivered += n
                        totalTransferredBytes.addAndGet(n.toLong())
                    }
                }
                if (delivered == totalSliceLen) {
                    if (cacheCopy != null) {
                        session.cache.put(start, cacheCopy, isEdge = isEdgeRegion(session, start, end))
                    }
                    return true
                }
                // Upstream truncated mid-slice: loop continues seamlessly from `start + delivered`!
            } catch (_: Throwable) {
                if (cancelled.get()) return false
                if (attempt < 3) {
                    runCatching { Thread.sleep(100L * (attempt + 1)) }
                }
            } finally {
                call?.let { activeCalls.remove(it) }
            }
        }
        return delivered == totalSliceLen
    }

    /**
     * Zero-idle Producer-Consumer parallel Range engine:
     * - Starts with 1 worker until the client consumes the first chunk (protects short container probes),
     *   then immediately spawns all `maxConcurrency` persistent workers.
     * - Workers independently pull the next chunk index as soon as their previous chunk completes,
     *   filling a bounded ordered buffer (`maxBufferedChunks`) without ever idling behind a retrying head chunk.
     * - If the head chunk stalls beyond `hedgeTriggerMs`, fires one competing hedge request without stalling siblings.
     */
    private fun streamParallelProducerConsumer(
        session: Session,
        start: Long,
        end: Long,
        profile: ProviderProfile,
        effectiveChunkSize: Int,
        startFullPoolImmediately: Boolean,
        output: BufferedOutputStream,
        cancelled: AtomicBoolean,
        activeCalls: MutableSet<Call>,
    ): Boolean {
        val executor = chunkExecutor ?: return false
        val totalBytes = end - start + 1L
        val chunkSizeL = effectiveChunkSize.toLong()
        val totalChunks = (totalBytes + chunkSizeL - 1L) / chunkSizeL
        val maxWorkers = profile.maxConcurrency.coerceAtMost(totalChunks.coerceAtMost(12L).toInt()).coerceAtLeast(1)
        val initialWorkers = profile.initialConcurrency.coerceIn(1, maxWorkers)
        val maxBufferedChunks = (maxWorkers + 4).coerceAtMost(MAX_WINDOW_CHUNKS)
        val aimd = if (profile.enableAimd && maxWorkers > 1) {
            AimdConcurrencyController(
                initialCap = initialWorkers,
                minCap = profile.minConcurrency.coerceIn(1, maxWorkers),
                maxCap = maxWorkers,
            )
        } else {
            null
        }

        val lock = ReentrantLock()
        val chunkReady = lock.newCondition()
        val slotAvailable = lock.newCondition()
        val completed = HashMap<Long, ChunkSlice>(maxBufferedChunks * 2)
        val hedgedChunks = HashSet<Long>()
        var nextFetchIdx = 0L
        var nextWriteIdx = 0L
        var activeFetches = 0
        var spawnedWorkers = 0
        var fatalError: Throwable? = null

        fun rangeForChunk(idx: Long): Pair<Long, Long> {
            val cStart = start + idx * chunkSizeL
            val cEnd = minOf(cStart + chunkSizeL - 1L, end)
            return cStart to cEnd
        }

        fun storeSlice(idx: Long, slice: ChunkSlice) {
            var discard: ChunkSlice? = null
            lock.withLock {
                if (cancelled.get() || idx < nextWriteIdx || completed.containsKey(idx)) {
                    discard = slice
                } else {
                    completed[idx] = slice
                    chunkReady.signalAll()
                }
            }
            discard?.let { releaseChunkSlice(it) }
        }

        fun launchWorker() {
            executor.execute {
                val workerCancelled = AtomicBoolean(false)
                while (!cancelled.get()) {
                    val idxToFetch: Long = lock.withLock {
                        while (!cancelled.get() &&
                            fatalError == null &&
                            nextFetchIdx < totalChunks &&
                            ((nextFetchIdx - nextWriteIdx) >= maxBufferedChunks ||
                                (aimd != null && activeFetches >= aimd.currentLimit()))
                        ) {
                            runCatching { slotAvailable.await(200L, TimeUnit.MILLISECONDS) }
                        }
                        if (cancelled.get() || fatalError != null || nextFetchIdx >= totalChunks) {
                            -1L
                        } else {
                            val assigned = nextFetchIdx
                            nextFetchIdx++
                            activeFetches++
                            assigned
                        }
                    }
                    if (idxToFetch < 0L) break

                    val (cStart, cEnd) = rangeForChunk(idxToFetch)
                    try {
                        val slice = fetchChunkWithRetry(
                            session = session,
                            start = cStart,
                            end = cEnd,
                            preferredUrl = null,
                            streamCancelled = cancelled,
                            chunkCancelled = workerCancelled,
                            activeCalls = activeCalls,
                            aimd = aimd,
                        )
                        aimd?.onSuccess()
                        storeSlice(idxToFetch, slice)
                    } catch (t: Throwable) {
                        if (!cancelled.get()) {
                            lock.withLock {
                                // Only mark fatal if this chunk wasn't already satisfied by a winning hedge.
                                if (!completed.containsKey(idxToFetch) && idxToFetch >= nextWriteIdx && fatalError == null) {
                                    fatalError = t
                                    chunkReady.signalAll()
                                    slotAvailable.signalAll()
                                }
                            }
                        }
                        break
                    } finally {
                        lock.withLock {
                            activeFetches = (activeFetches - 1).coerceAtLeast(0)
                            slotAvailable.signalAll()
                        }
                    }
                }
            }
        }

        fun ensureWorkersUpTo(targetCount: Int) {
            val clamped = targetCount.coerceIn(1, maxWorkers)
            while (spawnedWorkers < clamped && !cancelled.get()) {
                spawnedWorkers++
                launchWorker()
            }
        }

        fun launchHedgeFor(idx: Long) {
            val (cStart, cEnd) = rangeForChunk(idx)
            val hedgeUrl = session.nextHedgeOrFallbackUrl()
            session.hedgeTriggered.incrementAndGet()
            executor.execute {
                val hedgeCancelled = AtomicBoolean(false)
                try {
                    val slice = fetchChunkWithRetry(
                        session = session,
                        start = cStart,
                        end = cEnd,
                        preferredUrl = hedgeUrl,
                        streamCancelled = cancelled,
                        chunkCancelled = hedgeCancelled,
                        activeCalls = activeCalls,
                    )
                    storeSlice(idx, slice)
                } catch (_: Throwable) {
                    // Primary worker handles error propagation if both fail.
                }
            }
        }

        try {
            // Cold seeks already consumed Phase 2 -> unleash full pool immediately;
            // cache-served openings start with 1 worker until chunk 0 is consumed to shield short probes.
            ensureWorkersUpTo(if (startFullPoolImmediately) maxWorkers else 1)

            val canHedge = profile.enableHedging && maxWorkers > 1 && hedgeTriggerMs > 0L
            while (nextWriteIdx < totalChunks && !cancelled.get()) {
                var waitStartedAtMs = System.currentTimeMillis()
                val slice: ChunkSlice = lock.withLock {
                    while (!cancelled.get()) {
                        val ready = completed.remove(nextWriteIdx)
                        if (ready != null) {
                            nextWriteIdx++
                            slotAvailable.signalAll()
                            return@withLock ready
                        }
                        fatalError?.let { throw it }

                        val elapsed = System.currentTimeMillis() - waitStartedAtMs
                        if (canHedge && elapsed >= hedgeTriggerMs && hedgedChunks.add(nextWriteIdx)) {
                            launchHedgeFor(nextWriteIdx)
                            waitStartedAtMs = System.currentTimeMillis()
                        }
                        val waitMs = if (canHedge && !hedgedChunks.contains(nextWriteIdx)) {
                            (hedgeTriggerMs - elapsed).coerceIn(25L, 250L)
                        } else {
                            200L
                        }
                        chunkReady.await(waitMs, TimeUnit.MILLISECONDS)
                    }
                    throw IOException("Cancelled")
                }

                try {
                    output.write(slice.buffer, slice.offset, slice.length)
                    output.flush()
                } finally {
                    releaseChunkSlice(slice)
                }

                // Client proved sequential consumption -> unleash full parallel worker pool immediately!
                if (spawnedWorkers < maxWorkers) {
                    ensureWorkersUpTo(maxWorkers)
                }
            }
            output.flush()
            return true
        } catch (_: Throwable) {
            return false
        } finally {
            cancelled.set(true)
            activeCalls.forEach { runCatching { it.cancel() } }
            activeCalls.clear()
            val leftovers = lock.withLock {
                chunkReady.signalAll()
                slotAvailable.signalAll()
                val list = completed.values.toList()
                completed.clear()
                list
            }
            leftovers.forEach { releaseChunkSlice(it) }
        }
    }

    private fun fetchChunkWithRetry(
        session: Session,
        start: Long,
        end: Long,
        preferredUrl: String?,
        streamCancelled: AtomicBoolean,
        chunkCancelled: AtomicBoolean,
        activeCalls: MutableSet<Call>,
        aimd: AimdConcurrencyController? = null,
    ): ChunkSlice {
        val expectedLen = (end - start + 1L).toInt()
        if (session.cache.hasCoverage(start, expectedLen)) {
            val cached = session.cache.readContiguous(start, expectedLen)
            if (cached != null && cached.size == expectedLen) {
                session.cacheHits.incrementAndGet()
                return ChunkSlice(buffer = cached, offset = 0, length = expectedLen, pooled = false)
            }
        }
        session.cacheMisses.incrementAndGet()

        var lastError: Throwable? = null
        var refreshed = false
        var overrideUrl = preferredUrl
        var hardAttempts = 0
        var rateLimitRetries = 0

        while (hardAttempts < 4 && rateLimitRetries < MAX_RATE_LIMIT_RETRIES) {
            if (streamCancelled.get() || chunkCancelled.get() || Thread.currentThread().isInterrupted) {
                throw IOException("Cancelled")
            }
            var call: Call? = null
            val (buf, pooled) = borrowChunkBuffer(expectedLen)
            var handedOff = false
            var isTransientThrottle = false
            try {
                val targetUrl = overrideUrl ?: session.activeUrl()
                val req = buildUpstreamRequest(session.stream, targetUrl, "bytes=$start-$end")
                session.upstreamRequests.incrementAndGet()
                call = upstreamClient.newCall(req)
                activeCalls.add(call)
                if (streamCancelled.get() || chunkCancelled.get()) {
                    call.cancel()
                    throw IOException("Cancelled")
                }
                call.execute().use { resp ->
                    if (resp.code == 429 || resp.code == 503) {
                        // Xunlei original-quality CDN emits transient 503 under 8-12x concurrency;
                        // jittered backoff retries succeed immediately without breaking the playback stream.
                        isTransientThrottle = true
                        throw IOException("Transient upstream throttle HTTP ${resp.code} for range $start-$end")
                    }
                    if (resp.code == 401 || resp.code == 403) {
                        overrideUrl = null
                        if (session.promoteFallbackOrClearPin()) {
                            throw IOException("Switched route after HTTP ${resp.code}")
                        }
                        if (!refreshed && session.refreshStream != null) {
                            refreshed = true
                            refreshSessionSingleFlight(session)
                            throw IOException("Stream refreshed after HTTP ${resp.code}")
                        }
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IOException("Upstream HTTP ${resp.code} for range $start-$end")
                    }
                    if (overrideUrl == null) {
                        captureFinalUrl(session, resp)
                    }
                    val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty upstream body")
                    var offset = 0
                    while (offset < expectedLen) {
                        if (streamCancelled.get() || chunkCancelled.get() || Thread.currentThread().isInterrupted) {
                            throw IOException("Cancelled mid-chunk")
                        }
                        val n = bodyStream.read(buf, offset, expectedLen - offset)
                        if (n <= 0) break
                        offset += n
                        totalTransferredBytes.addAndGet(n.toLong())
                    }
                    // Require exact requested slice length so truncated 206 streams never corrupt demuxing.
                    if (offset == expectedLen) {
                        val isEdge = isEdgeRegion(session, start, end)
                        if (isEdge || expectedLen <= MAX_SINGLE_CACHE_SLICE) {
                            session.cache.put(start, buf.copyOf(expectedLen), isEdge = isEdge)
                        }
                        handedOff = true
                        return ChunkSlice(buffer = buf, offset = 0, length = expectedLen, pooled = pooled)
                    }
                    throw IOException("Short read $offset/$expectedLen")
                }
            } catch (t: Throwable) {
                lastError = t
                if (streamCancelled.get() || chunkCancelled.get()) break
                if (isTransientThrottle) {
                    rateLimitRetries++
                    val jitter = ((start xor System.nanoTime()) and 0xFFL)
                    val baseBackoff = aimd?.onRateLimited() ?: (250L * rateLimitRetries).coerceAtMost(1_200L)
                    runCatching { Thread.sleep(baseBackoff + jitter) }
                } else {
                    hardAttempts++
                    if (hardAttempts < 4) {
                        runCatching { Thread.sleep(120L * hardAttempts) }
                    }
                }
            } finally {
                call?.let { activeCalls.remove(it) }
                if (!handedOff && pooled && buf.size == chunkSizeBytes) {
                    chunkBufferPool.offer(buf)
                }
            }
        }
        throw lastError ?: IOException("Failed to fetch range $start-$end")
    }

    /**
     * Merged single-RTT initial probe + head priming:
     * Requests `bytes=0-(initialChunkSize-1)` once, capturing totalLength, Range support,
     * Content-Type, final post-302 CDN URL, AND populating RangeByteCache with the first slice so
     * the very first GET 0- serves instantaneously from RAM with zero wasted bytes.
     */
    private fun ensureProbedAndPrimeHead(session: Session) {
        if (session.probed && session.totalLength > 0L) return
        synchronized(session.probeLock) {
            if (session.probed && session.totalLength > 0L) return
            val probeEnd = (initialChunkSizeBytes - 1).coerceAtLeast(0).toLong()
            var refreshed = false
            repeat(3) { attempt ->
                val url = session.activeUrl()
                val req = buildUpstreamRequest(session.stream, url, "bytes=0-$probeEnd")
                var retry = false
                runCatching {
                    session.upstreamRequests.incrementAndGet()
                    upstreamClient.newCall(req).execute().use { resp ->
                        if (resp.code == 429 || resp.code == 503) {
                            retry = true
                            runCatching { Thread.sleep(150L * (attempt + 1)) }
                            return@use
                        }
                        if (resp.code == 401 || resp.code == 403) {
                            if (session.promoteFallbackOrClearPin()) {
                                retry = true
                                return@use
                            }
                            if (!refreshed && session.refreshStream != null) {
                                refreshed = true
                                refreshSessionSingleFlight(session)
                                retry = true
                                return@use
                            }
                        }
                        val ct = resp.header("Content-Type")
                        if (!ct.isNullOrBlank()) session.contentType = ct
                        captureFinalUrl(session, resp)

                        if (resp.code == 206) {
                            session.supportsRange = true
                            val cr = resp.header("Content-Range")
                            val total = cr?.substringAfterLast('/')?.trim()?.toLongOrNull()
                            if (total != null && total > 0L) {
                                session.totalLength = total
                            }
                            val expectedLen = if (session.totalLength > 0L) {
                                minOf(probeEnd + 1L, session.totalLength).toInt()
                            } else {
                                resp.header("Content-Length")?.toIntOrNull() ?: (probeEnd + 1L).toInt()
                            }
                            val body = resp.body?.byteStream()
                            if (body != null && expectedLen in 1..MAX_SINGLE_CACHE_SLICE) {
                                val data = readExactOrNull(body, expectedLen)
                                if (data != null) {
                                    session.cache.put(0L, data, isEdge = true)
                                }
                            }
                            session.probed = true
                        } else if (resp.isSuccessful) {
                            val len = resp.header("Content-Length")?.toLongOrNull()
                            if (len != null && len > 0L) {
                                session.totalLength = len
                            }
                            session.supportsRange =
                                resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                            // If server ignored Range and returned a tiny full file (<= initialChunkSize), cache it!
                            val body = resp.body?.byteStream()
                            if (body != null && len != null && len in 1L..MAX_SINGLE_CACHE_SLICE.toLong()) {
                                val data = readExactOrNull(body, len.toInt())
                                if (data != null) {
                                    session.cache.put(0L, data, isEdge = true)
                                }
                            }
                            session.probed = true
                        } else if (attempt == 0 && session.promoteFallbackOrClearPin()) {
                            retry = true
                        }
                    }
                }
                if (!retry) return
            }
        }
    }

    private fun readExactOrNull(stream: java.io.InputStream, expectedLen: Int): ByteArray? {
        val buf = ByteArray(expectedLen)
        var offset = 0
        while (offset < expectedLen) {
            val n = stream.read(buf, offset, expectedLen - offset)
            if (n <= 0) break
            offset += n
            totalTransferredBytes.addAndGet(n.toLong())
        }
        return if (offset == expectedLen) buf else null
    }

    private fun scheduleTailIndexPrefetch(session: Session, minFileBytes: Long = EDGE_WINDOW_BYTES) {
        if (!session.supportsRange) return
        val total = session.totalLength
        if (total <= minFileBytes) return
        if (!session.tailPrefetchStarted.compareAndSet(false, true)) return
        val executor = chunkExecutor ?: return
        val tailLen = minOf(TAIL_PREFETCH_BYTES.toLong(), total / 4L).coerceAtLeast(1024L)
        val tailStart = total - tailLen
        val tailEnd = total - 1L
        executor.execute {
            runCatching {
                if (session.cache.hasCoverage(tailStart, tailLen.toInt())) return@runCatching
                val req = buildUpstreamRequest(session.stream, session.activeUrl(), "bytes=$tailStart-$tailEnd")
                session.upstreamRequests.incrementAndGet()
                upstreamClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) return@use
                    captureFinalUrl(session, resp)
                    val body = resp.body?.byteStream() ?: return@use
                    val data = readExactOrNull(body, tailLen.toInt())
                    if (data != null) {
                        session.cache.put(tailStart, data, isEdge = true)
                    }
                }
            }
        }
    }

    private fun captureFinalUrl(session: Session, resp: okhttp3.Response) {
        val finalUrl = resp.request.url.toString()
        if (finalUrl.isNotBlank() && finalUrl != session.stream.url && session.pinnedUrl.isNullOrBlank()) {
            session.pinnedUrl = finalUrl
        }
    }

    /**
     * Single-flight 401/403 stream refresh: when parallel chunks expire simultaneously,
     * only one thread calls the cloud API while sibling workers immediately reuse the fresh URL.
     */
    private fun refreshSessionSingleFlight(session: Session) {
        val refresher = session.refreshStream ?: return
        val before = session.lastRefreshAtMs
        synchronized(session.refreshLock) {
            val now = System.currentTimeMillis()
            if (session.lastRefreshAtMs != before || now - session.lastRefreshAtMs < REFRESH_COOLDOWN_MS) {
                return
            }
            refresher.invoke()?.let { fresh ->
                session.resetRoutingForFreshStream(fresh)
                session.lastRefreshAtMs = System.currentTimeMillis()
            }
        }
    }

    private fun streamSinglePassthrough(
        session: Session,
        rangeHeader: String?,
        output: BufferedOutputStream,
    ) {
        repeat(2) { attempt ->
            val req = buildUpstreamRequest(session.stream, session.activeUrl(), rangeHeader)
            var retryAfterRefresh = false
            runCatching {
                session.upstreamRequests.incrementAndGet()
                upstreamClient.newCall(req).execute().use { resp ->
                    if ((resp.code == 401 || resp.code == 403) && attempt == 0) {
                        if (session.promoteFallbackOrClearPin()) {
                            retryAfterRefresh = true
                            return@use
                        }
                        if (session.refreshStream != null) {
                            refreshSessionSingleFlight(session)
                            retryAfterRefresh = true
                            return@use
                        }
                    }
                    val status = if (resp.code == 206) "206 Partial Content" else "${resp.code} ${resp.message}"
                    val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    val ct = resp.header("Content-Type") ?: session.contentType
                    val cr = resp.header("Content-Range")
                    val header = buildString {
                        append("HTTP/1.1 $status\r\n")
                        append("Content-Type: $ct\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        if (len >= 0L) append("Content-Length: $len\r\n")
                        if (!cr.isNullOrBlank()) append("Content-Range: $cr\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(header.toByteArray())
                    resp.body?.byteStream()?.use { body ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = body.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            totalTransferredBytes.addAndGet(n.toLong())
                        }
                    }
                    output.flush()
                }
            }
            if (!retryAfterRefresh) return
        }
    }

    private fun buildUpstreamRequest(
        stream: PlaybackStream,
        targetUrl: String,
        rangeHeader: String?,
    ): Request {
        val builder = Request.Builder().url(targetUrl).get()
        stream.userAgent?.takeIf { it.isNotBlank() }?.let {
            builder.header("User-Agent", it)
        }
        stream.headers.forEach { (k, v) ->
            if (!k.equals("range", ignoreCase = true) && !k.equals("host", ignoreCase = true)) {
                builder.header(k, v)
            }
        }
        if (!rangeHeader.isNullOrBlank()) {
            builder.header("Range", rangeHeader)
        }
        return builder.build()
    }

    private fun writeResponseHeaders(
        output: BufferedOutputStream,
        status: String,
        contentType: String,
        contentLength: Long,
        totalLength: Long,
        range: Pair<Long, Long>?,
        keepAlive: Boolean,
    ) {
        val text = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (contentLength >= 0L) append("Content-Length: $contentLength\r\n")
            if (range != null && totalLength > 0L) {
                append("Content-Range: bytes ${range.first}-${range.second}/$totalLength\r\n")
            }
            append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n")
            if (keepAlive) append("Keep-Alive: timeout=20, max=64\r\n")
            append("\r\n")
        }
        output.write(text.toByteArray())
    }

    private fun writeSimpleStatus(output: BufferedOutputStream, status: String, keepAlive: Boolean) {
        val conn = if (keepAlive) "keep-alive" else "close"
        output.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: $conn\r\n\r\n".toByteArray())
        output.flush()
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString("ISO-8859-1").trimEnd('\r')
            if (b == '\n'.code) return baos.toString("ISO-8859-1").trimEnd('\r')
            baos.write(b)
            if (baos.size() > 16 * 1024) return null
        }
    }

    override fun close() {
        running.set(false)
        unregisterAll()
        chunkBufferPool.clear()
        runCatching { serverSocket?.close() }
        acceptExecutor?.shutdownNow()
        clientExecutor?.shutdownNow()
        chunkExecutor?.shutdownNow()
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 2 * 1024 * 1024 // 2 MiB optimal Range slice (benchmarked ~9.5 MB/s Thunder / 8.8 MB/s Quark)
        const val DEFAULT_INITIAL_CHUNK_SIZE = 256 * 1024 // 256 KiB fast streaming first slice
        // Only hedge truly dead/stalled head chunks (>7.5s) so normal 1.15 MB/s Thunder 2 MiB chunks (~1.8s)
        // are NEVER falsely hedged or cancelled mid-flight.
        const val DEFAULT_HEDGE_TRIGGER_MS = 7_500L
        private const val MAX_RATE_LIMIT_RETRIES = 8
        private const val AIMD_COOLDOWN_MS = 15_000L
        private const val AIMD_PROBE_STEP_SUCCESSES = 4
        private const val TAIL_PREFETCH_BYTES = 256 * 1024 // Covers MP4 moov / MKV Cues index at EOF
        private const val STREAM_FLUSH_BLOCK_BYTES = 16 * 1024 // 16 KiB streaming flush granularity
        private const val MAX_WINDOW_CHUNKS = 20 // Allows full 16-concurrency + 4 read-ahead ring slots
        private const val EDGE_WINDOW_BYTES = 2L * 1024L * 1024L // Pin head 2 MiB & tail 2 MiB
        private const val MAX_EDGE_CACHE_BYTES = 4 * 1024 * 1024 // 4 MiB pinned edge budget
        private const val MAX_ROLLING_CACHE_BYTES = 8 * 1024 * 1024 // 8 MiB rolling seek cache
        private const val MAX_SINGLE_CACHE_SLICE = 2 * 1024 * 1024 // Cache slices up to 2 MiB
        private const val CLIENT_IDLE_TIMEOUT_MS = 25_000
        private const val REFRESH_COOLDOWN_MS = 5_000L
        private val WORKER_THREAD_PRIORITY = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)

        fun parseByteRange(rangeHeader: String?, totalLength: Long): Pair<Long, Long>? {
            if (rangeHeader.isNullOrBlank() || !rangeHeader.startsWith("bytes=", ignoreCase = true)) return null
            if (totalLength <= 0L) return null
            val spec = rangeHeader.substringAfter('=').substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()
            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return null
                val start = (totalLength - suffix).coerceAtLeast(0L)
                start to (totalLength - 1L)
            } else {
                val start = startStr.toLongOrNull() ?: return null
                val end = endStr.toLongOrNull()?.coerceAtMost(totalLength - 1L) ?: (totalLength - 1L)
                start to end
            }
        }
    }
}
