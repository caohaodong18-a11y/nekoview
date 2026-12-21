package io.nekoview.player.core.cloud

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe, TTL-bounded in-memory cache + Single-Flight request deduplicator for cloud drives.
 *
 * Eliminates redundant network round-trips across:
 * 1) Click-to-prewarm -> PlayerActivity startup (shares the exact in-flight stream resolution)
 * 2) Re-opening / resuming the same movie while its signed direct link is still valid
 * 3) Directory back-navigation & post-load cloud subtitle lookup (reuses cached folder listing)
 */
class CloudCache(
    private val directoryTtlMs: Long = DEFAULT_DIRECTORY_TTL_MS,
    private val streamExpiryMarginMs: Long = DEFAULT_STREAM_EXPIRY_MARGIN_MS,
    private val defaultStreamTtlMs: Long = DEFAULT_STREAM_FALLBACK_TTL_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private data class DirEntry(
        val items: List<CloudFileEntry>,
        val expiresAtMs: Long,
    )

    private data class StreamEntry(
        val stream: PlaybackStream,
        val usableUntilMs: Long,
    )

    private val dirCache = ConcurrentHashMap<String, DirEntry>()
    private val streamCache = ConcurrentHashMap<String, StreamEntry>()
    private val inFlightMutex = Mutex()
    private val inFlightStreams = HashMap<String, CompletableDeferred<Result<PlaybackStream>>>()

    fun getDirectory(providerId: String, folderId: String, page: Int = 1): List<CloudFileEntry>? {
        val key = dirKey(providerId, folderId, page)
        val entry = dirCache[key] ?: return null
        if (clock() >= entry.expiresAtMs) {
            dirCache.remove(key, entry)
            return null
        }
        return entry.items
    }

    fun putDirectory(
        providerId: String,
        folderId: String,
        items: List<CloudFileEntry>,
        page: Int = 1,
    ) {
        if (dirCache.size > MAX_DIR_ENTRIES) {
            val now = clock()
            dirCache.entries.removeIf { now >= it.value.expiresAtMs }
            if (dirCache.size > MAX_DIR_ENTRIES) dirCache.clear()
        }
        dirCache[dirKey(providerId, folderId, page)] = DirEntry(
            items = items,
            expiresAtMs = clock() + directoryTtlMs,
        )
    }

    fun getCachedStream(providerId: String, fileId: String): PlaybackStream? {
        val key = streamKey(providerId, fileId)
        val entry = streamCache[key] ?: return null
        if (clock() >= entry.usableUntilMs) {
            streamCache.remove(key, entry)
            return null
        }
        return entry.stream
    }

    fun putStream(providerId: String, fileId: String, stream: PlaybackStream) {
        val now = clock()
        val usableUntil = when {
            stream.expiresAtMs == Long.MAX_VALUE -> Long.MAX_VALUE
            stream.expiresAtMs > now + streamExpiryMarginMs -> stream.expiresAtMs - streamExpiryMarginMs
            stream.expiresAtMs > now -> stream.expiresAtMs - ((stream.expiresAtMs - now) / 4L)
            else -> now + defaultStreamTtlMs
        }
        if (streamCache.size > MAX_STREAM_ENTRIES) {
            streamCache.entries.removeIf { now >= it.value.usableUntilMs }
        }
        streamCache[streamKey(providerId, fileId)] = StreamEntry(stream, usableUntil)
    }

    /**
     * Resolves a cloud playback stream with TTL caching and Single-Flight deduplication:
     * if click-to-prewarm and PlayerActivity request the same file simultaneously, only one
     * network API call executes and both callers await the same result.
     */
    suspend fun getOrResolveStream(
        providerId: String,
        fileId: String,
        forceRefresh: Boolean = false,
        resolver: suspend () -> Result<PlaybackStream>,
    ): Result<PlaybackStream> {
        val key = streamKey(providerId, fileId)
        if (!forceRefresh) {
            getCachedStream(providerId, fileId)?.let { return Result.success(it) }
        } else {
            streamCache.remove(key)
        }

        var isOwner = false
        val deferred = inFlightMutex.withLock {
            if (!forceRefresh) {
                getCachedStream(providerId, fileId)?.let { cached ->
                    return Result.success(cached)
                }
            }
            val existing = inFlightStreams[key]
            if (existing != null && !forceRefresh) {
                existing
            } else {
                isOwner = true
                CompletableDeferred<Result<PlaybackStream>>().also {
                    inFlightStreams[key] = it
                }
            }
        }

        if (!isOwner) {
            return deferred.await()
        }

        return try {
            val result = resolver()
            result.onSuccess { stream -> putStream(providerId, fileId, stream) }
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            val failure = Result.failure<PlaybackStream>(t)
            deferred.complete(failure)
            throw t
        } finally {
            inFlightMutex.withLock {
                if (inFlightStreams[key] === deferred) {
                    inFlightStreams.remove(key)
                }
            }
        }
    }

    fun invalidateStream(providerId: String, fileId: String) {
        streamCache.remove(streamKey(providerId, fileId))
    }

    fun invalidateDirectory(providerId: String, folderId: String? = null) {
        if (folderId == null) {
            val prefix = "$providerId:"
            dirCache.keys.removeAll { it.startsWith(prefix) }
        } else {
            val prefix = "$providerId:$folderId:"
            dirCache.keys.removeAll { it.startsWith(prefix) }
        }
    }

    fun clearProvider(providerId: String) {
        val prefix = "$providerId:"
        dirCache.keys.removeAll { it.startsWith(prefix) }
        streamCache.keys.removeAll { it.startsWith(prefix) }
    }

    fun clearAll() {
        dirCache.clear()
        streamCache.clear()
    }

    private fun dirKey(providerId: String, folderId: String, page: Int): String =
        "$providerId:$folderId:$page"

    private fun streamKey(providerId: String, fileId: String): String =
        "$providerId:$fileId"

    companion object {
        const val DEFAULT_DIRECTORY_TTL_MS = 90_000L
        const val DEFAULT_STREAM_EXPIRY_MARGIN_MS = 180_000L // Refresh 3 min before link expiry
        const val DEFAULT_STREAM_FALLBACK_TTL_MS = 10L * 60L * 1000L
        private const val MAX_DIR_ENTRIES = 128
        private const val MAX_STREAM_ENTRIES = 64
    }
}
