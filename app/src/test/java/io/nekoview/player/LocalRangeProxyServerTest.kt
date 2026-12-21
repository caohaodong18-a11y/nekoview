package io.nekoview.player

import io.nekoview.player.core.cloud.LocalRangeProxyServer
import io.nekoview.player.core.cloud.PlaybackStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class LocalRangeProxyServerTest {

    @Test
    fun parsesHttpByteRangesCorrectly() {
        assertEquals(0L to 99L, LocalRangeProxyServer.parseByteRange("bytes=0-99", 500))
        assertEquals(100L to 499L, LocalRangeProxyServer.parseByteRange("bytes=100-", 500))
        assertEquals(450L to 499L, LocalRangeProxyServer.parseByteRange("bytes=-50", 500))
        assertEquals(0L to 499L, LocalRangeProxyServer.parseByteRange("bytes=0-9999", 500))
    }

    @Test
    fun fansOutParallelRangesAndReassemblesExactBytes() {
        val payload = ByteArray(160 * 1024) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val headerBuf = ByteArrayOutputStream()
                        var prev = -1
                        var cur: Int
                        var emptyLine = 0
                        while (true) {
                            cur = input.read()
                            if (cur == -1) return@use
                            headerBuf.write(cur)
                            if (cur == '\n'.code) {
                                if (prev == '\r'.code && emptyLine == 1) break
                                emptyLine = 0
                            } else if (cur == '\r'.code) {
                                emptyLine++
                            } else {
                                emptyLine = -1
                            }
                            prev = cur
                        }
                        val reqText = headerBuf.toString("ISO-8859-1")
                        val rangeLine = reqText.lines().firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                        val rangeVal = rangeLine?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append(if (parsed != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            if (parsed != null) {
                                append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            }
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024, // 5 parallel chunks across 160 KB
            defaultConcurrency = { 4 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/video.mp4"),
            )
            val client = OkHttpClient()

            // Full parallel download verification
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val downloaded = resp.body!!.bytes()
                assertArrayEquals(payload, downloaded)
            }

            // Mid-file seek (206 Partial Content) verification
            val seekReq = Request.Builder().url(proxyUrl).header("Range", "bytes=50000-99999").get().build()
            client.newCall(seekReq).execute().use { resp ->
                assertEquals(206, resp.code)
                val part = resp.body!!.bytes()
                assertArrayEquals(payload.copyOfRange(50000, 100000), part)
            }

            // Session unregister prevents memory leaks and returns 404
            proxy.unregisterSessionByUrl(proxyUrl)
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(404, resp.code)
            }
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun singleFlightRefreshesOnlyOnceOnParallel403() {
        val payload = ByteArray(128 * 1024) { i -> ((i * 17 + 3) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val refreshCount = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val headerBuf = ByteArrayOutputStream()
                        var prev = -1
                        var cur: Int
                        var emptyLine = 0
                        while (true) {
                            cur = input.read()
                            if (cur == -1) return@use
                            headerBuf.write(cur)
                            if (cur == '\n'.code) {
                                if (prev == '\r'.code && emptyLine == 1) break
                                emptyLine = 0
                            } else if (cur == '\r'.code) {
                                emptyLine++
                            } else {
                                emptyLine = -1
                            }
                            prev = cur
                        }
                        val reqText = headerBuf.toString("ISO-8859-1")
                        val firstLine = reqText.lineSequence().firstOrNull().orEmpty()
                        val rangeLine = reqText.lines().firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                        val rangeVal = rangeLine?.substringAfter(':')?.trim()
                        // Allow initial 0-0 probe; reject /expired on real chunks with 403
                        if (firstLine.contains("/expired") && rangeVal != "bytes=0-0") {
                            out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            out.flush()
                            return@use
                        }
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append(if (parsed != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            if (parsed != null) {
                                append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            }
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 16 * 1024, // 8 parallel chunks all hitting 403 simultaneously
            defaultConcurrency = { 8 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                stream = PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/expired"),
                refreshStream = {
                    refreshCount.incrementAndGet()
                    Thread.sleep(60)
                    PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/fresh")
                },
            )
            val client = OkHttpClient()
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val downloaded = resp.body!!.bytes()
                assertArrayEquals(payload, downloaded)
            }
            assertEquals(1, refreshCount.get())
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun retriesTruncated206ChunkInsteadOfReturningCorruptedBytes() {
        val payload = ByteArray(64 * 1024) { i -> ((i * 29 + 11) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val truncatedOnce = AtomicBoolean(false)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val headerBuf = ByteArrayOutputStream()
                        var prev = -1
                        var cur: Int
                        var emptyLine = 0
                        while (true) {
                            cur = input.read()
                            if (cur == -1) return@use
                            headerBuf.write(cur)
                            if (cur == '\n'.code) {
                                if (prev == '\r'.code && emptyLine == 1) break
                                emptyLine = 0
                            } else if (cur == '\r'.code) {
                                emptyLine++
                            } else {
                                emptyLine = -1
                            }
                            prev = cur
                        }
                        val reqText = headerBuf.toString("ISO-8859-1")
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val shouldTruncate = rangeVal != "bytes=0-0" && slice.size > 1024 && truncatedOnce.compareAndSet(false, true)
                        val bodyToSend = if (shouldTruncate) slice.copyOf(slice.size / 3) else slice
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${bodyToSend.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(bodyToSend)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024,
            defaultConcurrency = { 2 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/video.mp4"),
            )
            val client = OkHttpClient()
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val downloaded = resp.body!!.bytes()
                assertArrayEquals(payload, downloaded)
            }
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun refreshesExpiredUrlDuringInitialProbe() {
        val payload = ByteArray(32 * 1024) { i -> ((i * 13 + 5) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val refreshCount = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val headerBuf = ByteArrayOutputStream()
                        var prev = -1
                        var cur: Int
                        var emptyLine = 0
                        while (true) {
                            cur = input.read()
                            if (cur == -1) return@use
                            headerBuf.write(cur)
                            if (cur == '\n'.code) {
                                if (prev == '\r'.code && emptyLine == 1) break
                                emptyLine = 0
                            } else if (cur == '\r'.code) {
                                emptyLine++
                            } else {
                                emptyLine = -1
                            }
                            prev = cur
                        }
                        val reqText = headerBuf.toString("ISO-8859-1")
                        val firstLine = reqText.lineSequence().firstOrNull().orEmpty()
                        if (firstLine.contains("/expired")) {
                            out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            out.flush()
                            return@use
                        }
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append(if (parsed != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            if (parsed != null) {
                                append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            }
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 16 * 1024,
            defaultConcurrency = { 2 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                stream = PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/expired"),
                refreshStream = {
                    refreshCount.incrementAndGet()
                    PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/fresh")
                },
            )
            val client = OkHttpClient()
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(payload, resp.body!!.bytes())
            }
            assertEquals(1, refreshCount.get())
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun steppedInitialChunkAndHotEdgeCacheServeRepeatedProbesFromMemory() {
        val payload = ByteArray(128 * 1024) { i -> ((i * 37 + 19) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val upstreamRangeHits = AtomicInteger(0)
        val observedRanges = java.util.Collections.synchronizedList(mutableListOf<String>())

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val headerBuf = ByteArrayOutputStream()
                        var prev = -1
                        var cur: Int
                        var emptyLine = 0
                        while (true) {
                            cur = input.read()
                            if (cur == -1) return@use
                            headerBuf.write(cur)
                            if (cur == '\n'.code) {
                                if (prev == '\r'.code && emptyLine == 1) break
                                emptyLine = 0
                            } else if (cur == '\r'.code) {
                                emptyLine++
                            } else {
                                emptyLine = -1
                            }
                            prev = cur
                        }
                        val reqText = headerBuf.toString("ISO-8859-1")
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        if (rangeVal != null && rangeVal != "bytes=0-0") {
                            upstreamRangeHits.incrementAndGet()
                            observedRanges.add(rangeVal)
                        }
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024,
            initialChunkSizeBytes = 8 * 1024, // Stepped smaller first slice for fast TTFB
            defaultConcurrency = { 4 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/video.mp4"),
            )
            val client = OkHttpClient()

            // First full read populates the hot-edge LRU cache and uses 8 KiB initial slice
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(payload, resp.body!!.bytes())
            }
            assertTrue(observedRanges.contains("bytes=0-8191"))
            val hitsAfterFirstPass = upstreamRangeHits.get()

            // Second identical full read should be served 100% from hot-edge cache (0 new upstream hits)
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(payload, resp.body!!.bytes())
            }
            assertEquals(hitsAfterFirstPass, upstreamRangeHits.get())
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun arbitrarySubRangeHitsCacheAndPinsPostRedirectCdnUrl() {
        val payload = ByteArray(96 * 1024) { i -> ((i * 41 + 13) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val redirectHits = AtomicInteger(0)
        val cdnHits = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val reqText = readHttpRequestHeaders(input) ?: return@use
                        val firstLine = reqText.lineSequence().firstOrNull().orEmpty()
                        if (firstLine.contains("/gateway")) {
                            redirectHits.incrementAndGet()
                            val loc = "http://127.0.0.1:${upstream.localPort}/cdn-node/movie.mkv"
                            out.write("HTTP/1.1 302 Found\r\nLocation: $loc\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            out.flush()
                            return@use
                        }
                        cdnHits.incrementAndGet()
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/x-matroska\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024,
            initialChunkSizeBytes = 16 * 1024,
            defaultConcurrency = { 4 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/gateway/movie.mkv"),
            )
            val client = OkHttpClient()

            // First full read traverses /gateway once, then pins /cdn-node for all remaining chunks.
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(payload, resp.body!!.bytes())
            }
            assertEquals("302 gateway should only be hit once", 1, redirectHits.get())
            assertTrue(proxy.sessionMetrics(proxyUrl)?.pinnedUrlActive == true)

            val cdnHitsBeforeSubRanges = cdnHits.get()
            // Unaligned sub-range reads inside cached head/tail must hit RAM with 0 upstream requests.
            listOf(1234 to 7777, 16000 to 40000, 70000 to 90000).forEach { (s, e) ->
                val req = Request.Builder().url(proxyUrl).header("Range", "bytes=$s-$e").get().build()
                client.newCall(req).execute().use { resp ->
                    assertEquals(206, resp.code)
                    assertArrayEquals(payload.copyOfRange(s, e + 1), resp.body!!.bytes())
                }
            }
            assertEquals(cdnHitsBeforeSubRanges, cdnHits.get())
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun stragglerHedgingFailsOverToFastThunderFallbackUrl() {
        val payload = ByteArray(128 * 1024) { i -> ((i * 53 + 17) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val reqText = readHttpRequestHeaders(input) ?: return@use
                        val firstLine = reqText.lineSequence().firstOrNull().orEmpty()
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        // Stall slow primary node on chunk >= 16 KiB to simulate Thunder single-node throttling.
                        if (firstLine.contains("/slow-primary") && start >= 16 * 1024L) {
                            runCatching { Thread.sleep(2500L) }
                        }
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024,
            initialChunkSizeBytes = 16 * 1024,
            defaultConcurrency = { 4 },
            hedgeTriggerMs = 150L,
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(
                    url = "http://127.0.0.1:${upstream.localPort}/slow-primary/movie.mp4",
                    fallbackUrls = listOf("http://127.0.0.1:${upstream.localPort}/fast-origin/movie.mp4"),
                    providerId = "thunder",
                ),
            )
            val client = OkHttpClient()
            val startMs = System.currentTimeMillis()
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(payload, resp.body!!.bytes())
            }
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected hedging to finish well under 2.5s stall, took ${elapsedMs}ms", elapsedMs < 1500L)
            assertTrue("Expected hedge trigger >= 1", (proxy.sessionMetrics(proxyUrl)?.hedgeTriggered ?: 0L) >= 1L)
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun slowStartPreventsAbortedConnectionBurstOnShortHeaderProbe() {
        val payload = ByteArray(512 * 1024) { i -> (i and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val upstreamHits = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val reqText = readHttpRequestHeaders(input) ?: return@use
                        upstreamHits.incrementAndGet()
                        // Simulate realistic cloud-drive RTT (~20ms) so short-lived header probes close before
                        // sequential playback ramp-up begins.
                        runCatching { Thread.sleep(20L) }
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/x-matroska\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 64 * 1024,
            initialChunkSizeBytes = 32 * 1024,
            defaultConcurrency = { 8 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(
                    url = "http://127.0.0.1:${upstream.localPort}/probe.mkv",
                    providerId = "quark",
                ),
            )
            // Simulate libmpv opening `Range: bytes=0-`, reading only 4 KiB of header, then aborting the socket to jump to EOF.
            // Must call `call.cancel()` rather than plain `resp.close()` because OkHttp's Keep-Alive close()
            // intentionally drains up to 100ms of remaining body bytes to reuse the connection.
            val client = OkHttpClient()
            val req = Request.Builder().url(proxyUrl).header("Range", "bytes=0-").get().build()
            val call = client.newCall(req)
            call.execute().use { resp ->
                assertEquals(206, resp.code)
                val headerBuf = ByteArray(4096)
                var read = 0
                val stream = resp.body!!.byteStream()
                while (read < headerBuf.size) {
                    val n = stream.read(headerBuf, read, headerBuf.size - read)
                    if (n <= 0) break
                    read += n
                }
                assertEquals(4096, read)
                assertArrayEquals(payload.copyOfRange(0, 4096), headerBuf)
                call.cancel()
            }
            Thread.sleep(100L)
            // Must NOT blast 8-12 parallel connections into Quark/Thunder on a short container probe.
            assertTrue("Expected <= 2 upstream hits for short probe, got ${upstreamHits.get()}", upstreamHits.get() <= 2)
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun prewarmPrimesHeadAndTailBeforeClientOpens() {
        val payload = ByteArray(128 * 1024) { i -> ((i * 19 + 3) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val upstreamHits = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val reqText = readHttpRequestHeaders(input) ?: return@use
                        upstreamHits.incrementAndGet()
                        // Simulate realistic cloud-drive RTT (~20ms) so short-lived header probes close before
                        // sequential playback ramp-up begins.
                        runCatching { Thread.sleep(20L) }
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024,
            initialChunkSizeBytes = 16 * 1024,
            defaultConcurrency = { 4 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(url = "http://127.0.0.1:${upstream.localPort}/prewarm.mp4"),
            )
            proxy.prewarmSession(proxyUrl)
            // Wait briefly for background head + tail prewarm to finish.
            val deadline = System.currentTimeMillis() + 2000L
            while (System.currentTimeMillis() < deadline && upstreamHits.get() < 2) {
                Thread.sleep(20L)
            }
            Thread.sleep(80L)
            val hitsAfterPrewarm = upstreamHits.get()
            assertEquals(2, hitsAfterPrewarm)

            val client = OkHttpClient()
            // Reading head (moov/ftyp) and tail (Cues/moov) should hit RAM with 0 additional upstream requests!
            client.newCall(Request.Builder().url(proxyUrl).header("Range", "bytes=0-8191").get().build()).execute().use { resp ->
                assertEquals(206, resp.code)
                assertArrayEquals(payload.copyOfRange(0, 8192), resp.body!!.bytes())
            }
            val tailStart = payload.size - 8192
            client.newCall(Request.Builder().url(proxyUrl).header("Range", "bytes=$tailStart-${payload.size - 1}").get().build()).execute().use { resp ->
                assertEquals(206, resp.code)
                assertArrayEquals(payload.copyOfRange(tailStart, payload.size), resp.body!!.bytes())
            }
            assertEquals(hitsAfterPrewarm, upstreamHits.get())
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun recoversGracefullyFromTransient503BurstWithoutDroppingStream() {
        val payload = ByteArray(128 * 1024) { i -> ((i * 23 + 9) and 0xFF).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val keepRunning = AtomicBoolean(true)
        val injected503Count = AtomicInteger(0)

        val serverThread = thread(isDaemon = true) {
            while (keepRunning.get()) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val out = BufferedOutputStream(s.getOutputStream())
                        val reqText = readHttpRequestHeaders(input) ?: return@use
                        val rangeVal = reqText.lines()
                            .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val parsed = LocalRangeProxyServer.parseByteRange(rangeVal, payload.size.toLong())
                        val (start, end) = parsed ?: (0L to (payload.size - 1L))
                        // Simulate Xunlei CDN returning 5 transient HTTP 503 responses on parallel chunks.
                        if (start >= 16 * 1024L && injected503Count.incrementAndGet() <= 5) {
                            out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            out.flush()
                            return@use
                        }
                        val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                        val respHeader = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/x-matroska\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(respHeader.toByteArray())
                        out.write(slice)
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalRangeProxyServer(
            chunkSizeBytes = 32 * 1024,
            initialChunkSizeBytes = 16 * 1024,
            defaultConcurrency = { 4 },
        )
        try {
            val proxyUrl = proxy.registerSession(
                PlaybackStream(
                    url = "http://127.0.0.1:${upstream.localPort}/remux.mkv",
                    providerId = "thunder",
                ),
            )
            val client = OkHttpClient()
            client.newCall(Request.Builder().url(proxyUrl).get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(payload, resp.body!!.bytes())
            }
            assertTrue("Expected transient 503 burst to have been exercised", injected503Count.get() >= 5)
        } finally {
            keepRunning.set(false)
            proxy.close()
            upstream.close()
            serverThread.join(1000)
        }
    }

    private fun readHttpRequestHeaders(input: BufferedInputStream): String? {
        val headerBuf = ByteArrayOutputStream()
        var prev = -1
        var cur: Int
        var emptyLine = 0
        while (true) {
            cur = input.read()
            if (cur == -1) return null
            headerBuf.write(cur)
            if (cur == '\n'.code) {
                if (prev == '\r'.code && emptyLine == 1) break
                emptyLine = 0
            } else if (cur == '\r'.code) {
                emptyLine++
            } else {
                emptyLine = -1
            }
            prev = cur
        }
        return headerBuf.toString("ISO-8859-1")
    }
}
