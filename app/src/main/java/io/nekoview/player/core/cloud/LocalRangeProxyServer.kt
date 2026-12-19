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
import java.util.UUID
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
 * Solves two major cloud-drive playback bottlenecks for libmpv:
 * 1) Turns libmpv's single TCP stream into bounded parallel HTTP Range chunk requests (4/8/12x)
 *    with a fixed sliding window (zero OOM risk, immediate cancellation on seek/disconnect).
 * 2) Sends full raw Cookie / Referer / User-Agent headers via OkHttp without mpv's
 *    comma-delimited http-header-fields escaping pitfalls.
 */
class LocalRangeProxyServer(
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE,
    private val defaultConcurrency: () -> Int = { 8 },
    private val upstreamClient: OkHttpClient = defaultOkHttpClient(),
) : Closeable {

    private class Session(
        val id: String,
        @Volatile var stream: PlaybackStream,
        val refreshStream: (() -> PlaybackStream?)?,
        @Volatile var totalLength: Long = -1L,
        @Volatile var supportsRange: Boolean = false,
        @Volatile var contentType: String = "application/octet-stream",
        val refreshLock: Any = Any(),
        @Volatile var lastRefreshAtMs: Long = 0L,
    )

    private val sessions = ConcurrentHashMap<String, Session>()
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
            sessions.remove(id)
        }
    }

    fun unregisterAll() {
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

    private fun streamParallelRanges(
        session: Session,
        start: Long,
        end: Long,
        concurrency: Int,
        output: BufferedOutputStream,
    ) {
        val windowSize = (concurrency + 4).coerceAtMost(MAX_WINDOW_CHUNKS)
        val executor = chunkExecutor ?: return
        val inFlight = ArrayDeque<Future<ByteArray>>()
        val activeCalls = Collections.newSetFromMap(ConcurrentHashMap<Call, Boolean>())
        var nextOffset = start
        val cancelled = AtomicBoolean(false)

        fun enqueueMore() {
            while (nextOffset <= end && inFlight.size < windowSize && !cancelled.get()) {
                val chunkStart = nextOffset
                val chunkEnd = minOf(chunkStart + chunkSizeBytes - 1L, end)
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
                val bytes = future.get()
                output.write(bytes)
                enqueueMore()
            }
            output.flush()
        } catch (_: Throwable) {
            cancelled.set(true)
            activeCalls.forEach { runCatching { it.cancel() } }
            activeCalls.clear()
            while (inFlight.isNotEmpty()) {
                inFlight.removeFirst().cancel(true)
            }
        }
    }

    private fun fetchChunkWithRetry(
        session: Session,
        start: Long,
        end: Long,
        cancelled: AtomicBoolean,
        activeCalls: MutableSet<Call>,
    ): ByteArray {
        val expectedLen = (end - start + 1L).toInt()
        var lastError: Throwable? = null
        var refreshed = false

        repeat(3) { attempt ->
            if (cancelled.get() || Thread.currentThread().isInterrupted) {
                throw IOException("Cancelled")
            }
            var call: Call? = null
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
                    val out = ByteArrayOutputStream(expectedLen.coerceAtLeast(1024))
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelled.get() || Thread.currentThread().isInterrupted) {
                            throw IOException("Cancelled mid-chunk")
                        }
                        val n = bodyStream.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        totalTransferredBytes.addAndGet(n.toLong())
                    }
                    val data = out.toByteArray()
                    // Require the exact requested slice length to prevent truncated 206 streams from corrupting demuxing.
                    if (data.size == expectedLen) {
                        return data
                    }
                    throw IOException("Short read ${data.size}/$expectedLen")
                }
            } catch (t: Throwable) {
                lastError = t
                if (attempt < 2 && !cancelled.get()) {
                    runCatching { Thread.sleep(150L * (attempt + 1)) }
                }
            } finally {
                call?.let { activeCalls.remove(it) }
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
        sessions.clear()
        runCatching { serverSocket?.close() }
        acceptExecutor?.shutdownNow()
        clientExecutor?.shutdownNow()
        chunkExecutor?.shutdownNow()
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 1024 * 1024 // 1 MiB per Range slice
        private const val MAX_WINDOW_CHUNKS = 16 // Cap in-memory prefetch at ~16 MiB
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
