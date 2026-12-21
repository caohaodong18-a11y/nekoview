package io.nekoview.player.core.cloud

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Process-wide shared OkHttp foundation eliminating 7 isolated clients/pools/DNS caches.
 *
 * - Shares a single 32-connection keep-alive pool and 96-slot dispatcher across all cloud providers
 *   and LocalRangeProxyServer so TCP/TLS handshakes are reused across API calls, redirects, and chunks.
 * - Uses a short-TTL (60s) IPv4-first DNS cache to avoid 2-5s stalls on broken IPv6 routes while
 *   still keeping IPv6 addresses as fallback when IPv4 fails or is absent.
 * - Runs network dispatcher threads at slightly reduced priority so heavy parallel TLS decryption
 *   on high-bitrate streams never starves libmpv decode/Vulkan render threads.
 */
object SharedHttp {

    private const val DNS_CACHE_TTL_MS = 60_000L

    private class DnsCacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    internal class CachedIpv4FirstDns(
        private val delegate: Dns = Dns.SYSTEM,
        private val ttlMs: Long = DNS_CACHE_TTL_MS,
        private val clock: () -> Long = { System.currentTimeMillis() },
    ) : Dns {
        private val cache = ConcurrentHashMap<String, DnsCacheEntry>()

        override fun lookup(hostname: String): List<InetAddress> {
            val now = clock()
            val cached = cache[hostname]
            if (cached != null && now < cached.expiresAtMs && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
            val resolved = delegate.lookup(hostname)
            if (resolved.isEmpty()) return resolved
            // Put IPv4 ahead of IPv6 so OkHttp avoids stalling on flaky ISP IPv6 CDN paths,
            // while retaining IPv6 entries as automatic fallback.
            val ordered = sortIpv4First(resolved)
            if (cache.size > 128) {
                cache.entries.removeIf { now >= it.value.expiresAtMs }
            }
            cache[hostname] = DnsCacheEntry(ordered, now + ttlMs)
            return ordered
        }

        fun clear() = cache.clear()

        companion object {
            fun sortIpv4First(addresses: List<InetAddress>): List<InetAddress> {
                val ipv4 = ArrayList<InetAddress>(addresses.size)
                val other = ArrayList<InetAddress>(addresses.size)
                for (addr in addresses) {
                    if (addr is Inet4Address) ipv4.add(addr) else other.add(addr)
                }
                return if (ipv4.isEmpty() || other.isEmpty()) addresses else ipv4 + other
            }
        }
    }

    val dns: Dns = CachedIpv4FirstDns()

    private val sharedConnectionPool = ConnectionPool(32, 5, TimeUnit.MINUTES)

    private val sharedDispatcher: Dispatcher by lazy {
        val executor = ThreadPoolExecutor(
            0,
            Int.MAX_VALUE,
            60L,
            TimeUnit.SECONDS,
            SynchronousQueue(),
        ) { r ->
            Thread(r, "neko-okhttp").apply {
                isDaemon = true
                // Keep network/TLS threads slightly below render/decode threads to prevent frame drops.
                priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
            }
        }
        Dispatcher(executor).apply {
            maxRequests = 96
            maxRequestsPerHost = 32
        }
    }

    /** Base client shared across the app via `.newBuilder()` so pool & dispatcher are always reused. */
    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(sharedDispatcher)
            .connectionPool(sharedConnectionPool)
            .dns(dns)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .build()
    }

    /** Cloud API calls (Quark / Thunder / Baidu / WebDAV). */
    val apiClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Streaming Range chunk proxy client:
     * - Forces HTTP/1.1 so parallel Range workers open independent TCP streams instead of
     *   coalescing onto a single HTTP/2 connection (which triggers per-TCP CDN rate limits),
     *   and cuts Xunlei CDN TTFB nearly in half (184ms vs 359ms measured on device).
     */
    val proxyClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /** Non-redirecting API client (used by Baidu dlink capture). */
    val noRedirectClient: OkHttpClient by lazy {
        apiClient.newBuilder()
            .followRedirects(false)
            .build()
    }

    /** Fast 5-second redirect probe client. */
    val fastRedirectClient: OkHttpClient by lazy {
        apiClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }
}
