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
}
