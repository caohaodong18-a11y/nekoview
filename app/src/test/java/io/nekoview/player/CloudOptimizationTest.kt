package io.nekoview.player

import io.nekoview.player.core.cloud.CloudCache
import io.nekoview.player.core.cloud.CloudFileEntry
import io.nekoview.player.core.cloud.LocalRangeProxyServer
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.cloud.SharedHttp
import io.nekoview.player.core.engine.MpvVideoTuning
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class CloudOptimizationTest {

    @Test
    fun cloudCacheDeduplicatesConcurrentStreamResolutionsSingleFlight() = runBlocking {
        val now = AtomicLong(1_700_000_000_000L)
        val cache = CloudCache(
            directoryTtlMs = 60_000L,
            streamExpiryMarginMs = 180_000L,
            clock = { now.get() },
        )
        val networkCalls = AtomicInteger(0)

        val results = (1..8).map {
            async {
                cache.getOrResolveStream("thunder", "file_001") {
                    networkCalls.incrementAndGet()
                    delay(40L)
                    Result.success(
                        PlaybackStream(
                            url = "https://cdn.example/movie.mkv",
                            expiresAtMs = now.get() + 600_000L,
                            providerId = "thunder",
                        ),
                    )
                }
            }
        }.awaitAll()

        assertEquals(1, networkCalls.get())
        assertTrue(results.all { it.getOrNull()?.url == "https://cdn.example/movie.mkv" })

        // Still cached before expiry margin (600s - 180s = 420s).
        now.addAndGet(300_000L)
        assertNotNull(cache.getCachedStream("thunder", "file_001"))

        // Automatically expires 3 minutes before link expiry so playback never hits stale links.
        now.addAndGet(150_000L)
        assertNull(cache.getCachedStream("thunder", "file_001"))
    }

    @Test
    fun cloudCacheDirectoryTtlAndInvalidationWorkCorrectly() {
        val now = AtomicLong(1_000L)
        val cache = CloudCache(directoryTtlMs = 30_000L, clock = { now.get() })
        val entries = listOf(CloudFileEntry(id = "f1", name = "movie.mkv", isDirectory = false))

        cache.putDirectory("quark", "0", entries)
        assertEquals(entries, cache.getDirectory("quark", "0"))

        now.addAndGet(31_000L)
        assertNull(cache.getDirectory("quark", "0"))

        cache.putDirectory("quark", "0", entries)
        cache.invalidateDirectory("quark")
        assertNull(cache.getDirectory("quark", "0"))
    }

    @Test
    fun cachedIpv4FirstDnsOrdersIpv4AheadAndCachesLookups() {
        val now = AtomicLong(10_000L)
        val lookups = AtomicInteger(0)
        val v6 = InetAddress.getByName("240e:1234::1")
        val v4 = InetAddress.getByName("119.29.29.29")
        val delegate = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                lookups.incrementAndGet()
                return listOf(v6, v4)
            }
        }
        val dns = SharedHttp.CachedIpv4FirstDns(delegate = delegate, ttlMs = 60_000L, clock = { now.get() })

        val first = dns.lookup("cdn.xunlei.com")
        assertTrue(first[0] is Inet4Address)
        assertTrue(first[1] is Inet6Address)
        assertEquals(1, lookups.get())

        // Second lookup within TTL hits memory cache.
        val second = dns.lookup("cdn.xunlei.com")
        assertEquals(first, second)
        assertEquals(1, lookups.get())

        // After TTL expires, refreshes from delegate.
        now.addAndGet(61_000L)
        dns.lookup("cdn.xunlei.com")
        assertEquals(2, lookups.get())
    }

    @Test
    fun mpvStreamingOptionsPreventSawtoothFrameDropsAndFormatDirectResumeStart() {
        val opts = MpvVideoTuning.streamingOptions(isHighRamDevice = true).toMap()
        assertEquals("no", opts["cache-pause-initial"])
        assertEquals("2.5", opts["cache-pause-wait"])
        assertEquals("45", opts["demuxer-readahead-secs"])
        assertTrue(opts["stream-lavf-o"]?.contains("multiple_requests=1") == true)
        assertEquals((96 * 1024 * 1024).toString(), opts["demuxer-max-bytes"])

        assertEquals("none", MpvVideoTuning.formatStartPositionOption(0L))
        assertEquals("none", MpvVideoTuning.formatStartPositionOption(1500L))
        assertEquals("+125.500", MpvVideoTuning.formatStartPositionOption(125_500L))
    }

    @Test
    fun aimdConcurrencyControllerProbesUpSlowlyAndHalvesOnRateLimitWithCooldown() {
        val now = AtomicLong(100_000L)
        val aimd = LocalRangeProxyServer.AimdConcurrencyController(
            initialCap = 4,
            minCap = 2,
            maxCap = 8,
            cooldownMs = 15_000L,
            probeStepSuccesses = 4,
            clock = { now.get() },
        )

        assertEquals(4, aimd.currentLimit())
        // 4 consecutive clean chunks -> steps up to 5, another 4 -> 6.
        repeat(4) { aimd.onSuccess() }
        assertEquals(5, aimd.currentLimit())
        repeat(4) { aimd.onSuccess() }
        assertEquals(6, aimd.currentLimit())

        // A single HTTP 503 immediately halves concurrency (6 -> 3) and enters 15s cooldown.
        val backoff = aimd.onRateLimited()
        assertTrue(backoff >= 450L)
        assertEquals(3, aimd.currentLimit())

        // During cooldown, successes must NOT raise concurrency back up.
        now.addAndGet(5_000L)
        repeat(10) { aimd.onSuccess() }
        assertEquals(3, aimd.currentLimit())

        // After 15s cooldown expires, 4 clean chunks gently step concurrency up to 4.
        now.addAndGet(11_000L)
        repeat(4) { aimd.onSuccess() }
        assertEquals(4, aimd.currentLimit())
    }
}
