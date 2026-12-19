package io.nekoview.player.core.cloud

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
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
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight in-process HTTP/1.1 Range fan-out proxy bound strictly to 127.0.0.1:0.
 *
 * Solves three major cloud-drive playback bottlenecks for libmpv:
 * 1) Turns libmpv's single TCP stream into bounded parallel HTTP Range chunk requests (4/8/12x)
 *    using a fixed-size pooled ByteArray sliding window (near-zero GC churn, immediate seek cancel).
 * 2) Uses a smaller stepped initial chunk (256 KiB) plus an 8 MiB head/tail hot-chunk LRU cache
 *    so container header/index probes (MKV Cues / MP4 moov) and seeks start with minimal TTFB.
 * 3) Sends full raw Cookie / Referer / User-Agent headers via OkHttp without mpv's
 *    comma-delimited http-header-fields escaping pitfalls.
 */
class LocalRangeProxyServer(
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE,
    private val initialChunkSizeBytes: Int = minOf(DEFAULT_INITIAL_CHUNK_SIZE, chunkSizeBytes),
    private val defaultConcurrency: () -> Int = { 8 },
    private val upstreamClient: OkHttpClient = defaultOkHttpClient(),
) : Closeable {

    private class ChunkSlice(
        val buffer: ByteArray,
        val length: Int,
        val pooled: Boolean,
    )

    private class HotChunkCache(private val maxBytes: Int) {
        private val lock = Any()
        private var currentBytes = 0
        private val entries = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {}

        fun get(start: Long, expectedLen: Int): ByteArray? = synchronized(lock) {
            val cached = entries[start] ?: return null
            if (cached.size == expectedLen) cached else null
        }

        fun put(start: Long, data: ByteArray) {
            synchronized(lock) {
                if (data.size > maxBytes) return
                entries.remove(start)?.let { currentBytes -= it.size }
                entries[start] = data
                currentBytes += data.size
                val it = entries.entries.iterator()
                while (currentBytes > maxBytes && it.hasNext()) {
                    val eldest = it.next()
                    currentBytes -= eldest.value.size
                    it.remove()
                }
            }
        }

        fun clear() = synchronized(lock) {
            entries.clear()
            currentBytes = 0
        }
    }

    private class Session(
        val id: String,
        @Volatile var stream: PlaybackStream,
        val refreshStream: (() -> PlaybackStream?)?,
        @Volatile var totalLength: Long = -1L,
        @Volatile var supportsRange: Boolean = false,
        @Volatile var contentType: String = "application/octet-stream",
        val refreshLock: Any = Any(),
        @Volatile var lastRefreshAtMs: Long = 0L,
        val hotCache: HotChunkCache = HotChunkCache(MAX_HOT_CACHE_BYTES),
    )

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
            acceptExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "neko-proxy-accept").apply { isDaemon = true } }
            clientExecutor = Executors.newCachedThreadPool { r -> Thread(r, "neko-proxy-conn").apply { isDaemon = true } }
            chunkExecutor = ThreadPoolExecutor(
                8,
                32,
                30L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(),
                { r -> Thread(r, "neko-proxy-chunk").apply { isDaemon = true } },
            ).apply { allowCoreThreadTimeOut(true) }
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

    fun unregisterSessionByUrl(proxyUrl: String?) {
        if (proxyUrl.isNullOrBlank()) return
        val id = proxyUrl.substringAfter("/stream/", missingDelimiterValue = "").substringBefore('?').trim()
        if (id.isNotEmpty()) {
            sessions.remove(id)?.hotCache?.clear()
        }
    }

    fun unregisterAll() {
        sessions.values.forEach { it.hotCache.clear() }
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

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            try {
                val socket = ss.accept()
                socket.tcpNoDelay = true
                socket.soTimeout = 30_000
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

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }

            if (!path.startsWith("/stream/")) {
                writeSimpleStatus(output, "404 Not Found")
                return
            }
            val sessionId = path.removePrefix("/stream/").trim()
            val session = sessions[sessionId] ?: run {
                writeSimpleStatus(output, "404 Not Found")
                return
            }

            ensureProbed(session)
            val total = session.totalLength
            val rangeHeader = headers["range"]
            val parsedRange = parseByteRange(rangeHeader, total)

            if (method == "HEAD") {
                val status = if (parsedRange != null && total > 0L) "206 Partial Content" else "200 OK"
                val contentLen = when {
                    parsedRange != null -> parsedRange.second - parsedRange.first + 1L
                    total > 0L -> total
                    else -> -1L
                }
                writeResponseHeaders(output, status, session.contentType, contentLen, total, parsedRange)
                output.flush()
                return
            }

            // If upstream doesn't support Range or total length is unknown, stream directly via OkHttp.
            if (!session.supportsRange || total <= 0L) {
                streamSinglePassthrough(session, rangeHeader, output)
                return
            }

            val start = parsedRange?.first ?: 0L
            val end = parsedRange?.second ?: (total - 1L)
            if (start >= total || start > end) {
                output.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nConnection: close\r\n\r\n".toByteArray())
                output.flush()
                return
            }

            val status = if (parsedRange != null) "206 Partial Content" else "200 OK"
            val contentLength = end - start + 1L
            writeResponseHeaders(output, status, session.contentType, contentLength, total, start to end)
            output.flush()

            val concurrency = defaultConcurrency().coerceIn(1, 12)
            streamParallelRanges(session, start, end, concurrency, output)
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

    private fun isHotRegion(session: Session, start: Long, end: Long): Boolean {
        val total = session.totalLength
        if (total <= 0L) return false
        return start < HOT_EDGE_WINDOW_BYTES || end >= (total - HOT_EDGE_WINDOW_BYTES).coerceAtLeast(0L)
    }

    private fun streamParallelRanges(
        session: Session,
        start: Long,
        end: Long,
        concurrency: Int,
        output: BufferedOutputStream,
    ) {
        val windowSize = (concurrency + 4).coerceAtMost(MAX_WINDOW_CHUNKS)
        val executor = chunkExecutor ?: return
        val inFlight = ArrayDeque<Future<ChunkSlice>>()
        val activeCalls = Collections.newSetFromMap(ConcurrentHashMap<Call, Boolean>())
        var nextOffset = start
        var isFirstChunk = true
        val cancelled = AtomicBoolean(false)

        fun enqueueMore() {
            while (nextOffset <= end && inFlight.size < windowSize && !cancelled.get()) {
                val chunkStart = nextOffset
                val sliceSize = if (isFirstChunk) {
                    isFirstChunk = false
                    initialChunkSizeBytes.coerceIn(1024, chunkSizeBytes)
                } else {
                    chunkSizeBytes
                }
                val chunkEnd = minOf(chunkStart + sliceSize - 1L, end)
                nextOffset = chunkEnd + 1L
                inFlight.addLast(
                    executor.submit(Callable {
                        fetchChunkWithRetry(session, chunkStart, chunkEnd, cancelled, activeCalls)
                    }),
                )
            }
        }

        try {
            enqueueMore()
            while (inFlight.isNotEmpty() && !cancelled.get()) {
                val future = inFlight.removeFirst()
                val slice = future.get()
                try {
                    output.write(slice.buffer, 0, slice.length)
                } finally {
                    releaseChunkSlice(slice)
                }
                enqueueMore()
            }
            output.flush()
        } catch (_: Throwable) {
            cancelled.set(true)
            activeCalls.forEach { runCatching { it.cancel() } }
            activeCalls.clear()
            while (inFlight.isNotEmpty()) {
                val f = inFlight.removeFirst()
                if (f.isDone && !f.isCancelled) {
                    runCatching { releaseChunkSlice(f.get()) }
                } else {
                    f.cancel(true)
                }
            }
        }
    }

    private fun fetchChunkWithRetry(
        session: Session,
        start: Long,
        end: Long,
        cancelled: AtomicBoolean,
        activeCalls: MutableSet<Call>,
    ): ChunkSlice {
        val expectedLen = (end - start + 1L).toInt()
        val hotRegion = isHotRegion(session, start, end)
        if (hotRegion) {
            session.hotCache.get(start, expectedLen)?.let { cached ->
                return ChunkSlice(buffer = cached, length = cached.size, pooled = false)
            }
        }

        var lastError: Throwable? = null
        var refreshed = false

        repeat(3) { attempt ->
            if (cancelled.get() || Thread.currentThread().isInterrupted) {
                throw IOException("Cancelled")
            }
            var call: Call? = null
            val (buf, pooled) = borrowChunkBuffer(expectedLen)
            var handedOff = false
            try {
                val req = buildUpstreamRequest(session.stream, "bytes=$start-$end")
                call = upstreamClient.newCall(req)
                activeCalls.add(call)
                if (cancelled.get()) {
                    call.cancel()
                    throw IOException("Cancelled")
                }
                call.execute().use { resp ->
                    if ((resp.code == 401 || resp.code == 403) && !refreshed) {
                        refreshed = true
                        refreshSessionSingleFlight(session)
                        throw IOException("Stream refreshed after HTTP ${resp.code}")
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IOException("Upstream HTTP ${resp.code} for range $start-$end")
                    }
                    val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty upstream body")
                    var offset = 0
                    while (offset < expectedLen) {
                        if (cancelled.get() || Thread.currentThread().isInterrupted) {
                            throw IOException("Cancelled mid-chunk")
                        }
                        val n = bodyStream.read(buf, offset, expectedLen - offset)
                        if (n <= 0) break
                        offset += n
                        totalTransferredBytes.addAndGet(n.toLong())
                    }
                    // Require exact requested slice length so truncated 206 streams never corrupt demuxing.
                    if (offset == expectedLen) {
                        if (hotRegion) {
                            session.hotCache.put(start, buf.copyOf(expectedLen))
                        }
                        handedOff = true
                        return ChunkSlice(buffer = buf, length = expectedLen, pooled = pooled)
                    }
                    throw IOException("Short read $offset/$expectedLen")
                }
            } catch (t: Throwable) {
                lastError = t
                if (attempt < 2 && !cancelled.get()) {
                    runCatching { Thread.sleep(150L * (attempt + 1)) }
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
     * Single-flight 401/403 stream refresh: when 8-12 parallel chunks expire simultaneously,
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
                session.stream = fresh
                session.lastRefreshAtMs = System.currentTimeMillis()
            }
        }
    }

    private fun ensureProbed(session: Session) {
        if (session.totalLength > 0L) return
        synchronized(session) {
            if (session.totalLength > 0L) return
            repeat(2) { attempt ->
                val req = buildUpstreamRequest(session.stream, "bytes=0-0")
                var retryAfterRefresh = false
                runCatching {
                    upstreamClient.newCall(req).execute().use { resp ->
                        if ((resp.code == 401 || resp.code == 403) && attempt == 0 && session.refreshStream != null) {
                            refreshSessionSingleFlight(session)
                            retryAfterRefresh = true
                            return@use
                        }
                        val ct = resp.header("Content-Type")
                        if (!ct.isNullOrBlank()) session.contentType = ct
                        if (resp.code == 206) {
                            session.supportsRange = true
                            val cr = resp.header("Content-Range")
                            val total = cr?.substringAfterLast('/')?.trim()?.toLongOrNull()
                            if (total != null && total > 0L) {
                                session.totalLength = total
                            }
                        } else if (resp.isSuccessful) {
                            val len = resp.header("Content-Length")?.toLongOrNull()
                            if (len != null && len > 0L) {
                                session.totalLength = len
                            }
                            session.supportsRange = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                        }
                    }
                }
                if (!retryAfterRefresh) return
            }
        }
    }

    private fun streamSinglePassthrough(
        session: Session,
        rangeHeader: String?,
        output: BufferedOutputStream,
    ) {
        repeat(2) { attempt ->
            val req = buildUpstreamRequest(session.stream, rangeHeader)
            var retryAfterRefresh = false
            runCatching {
                upstreamClient.newCall(req).execute().use { resp ->
                    if ((resp.code == 401 || resp.code == 403) && attempt == 0 && session.refreshStream != null) {
                        refreshSessionSingleFlight(session)
                        retryAfterRefresh = true
                        return@use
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

    private fun buildUpstreamRequest(stream: PlaybackStream, rangeHeader: String?): Request {
        val builder = Request.Builder().url(stream.url).get()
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
    ) {
        val text = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (contentLength >= 0L) append("Content-Length: $contentLength\r\n")
            if (range != null && totalLength > 0L) {
                append("Content-Range: bytes ${range.first}-${range.second}/$totalLength\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(text.toByteArray())
    }

    private fun writeSimpleStatus(output: BufferedOutputStream, status: String) {
        output.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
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
        const val DEFAULT_CHUNK_SIZE = 1024 * 1024 // 1 MiB per Range slice
        const val DEFAULT_INITIAL_CHUNK_SIZE = 256 * 1024 // 256 KiB fast first-byte slice
        private const val MAX_WINDOW_CHUNKS = 16 // Cap in-memory prefetch at ~16 MiB
        private const val HOT_EDGE_WINDOW_BYTES = 4L * 1024L * 1024L // Cache MKV/MP4 head & tail probes
        private const val MAX_HOT_CACHE_BYTES = 8 * 1024 * 1024 // 8 MiB per-session LRU budget
        private const val REFRESH_COOLDOWN_MS = 5_000L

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

        private fun defaultOkHttpClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                // OkHttp defaults to maxRequestsPerHost = 5, which silently throttles 8/12-thread Range downloads.
                maxRequests = 64
                maxRequestsPerHost = 32
            }
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .build()
        }
    }
}
