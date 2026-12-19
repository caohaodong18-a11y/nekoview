package io.nekoview.player.core.scraper

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class LibraryEpisode(
    val id: String, // e.g. "quark:<fid>", "baidu:<path>", "webdav:<url>", "local:<uri>"
    val fileName: String,
    val sourceType: String, // "quark" | "baidu" | "webdav" | "local"
    val fileRef: String, // fid / path / url / content uri
    val parentFolderId: String = "0",
    val season: Int? = null,
    val episode: Int? = null,
    val badges: List<String> = emptyList(),
    val sizeBytes: Long = 0L,
)

@Serializable
data class LibraryMediaItem(
    val groupKey: String,
    val title: String,
    val originalTitle: String = "",
    val overview: String = "",
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val rating: Double? = null,
    val year: Int? = null,
    val category: MediaCategory = MediaCategory.UNKNOWN,
    val sourceLabel: String = "",
    val episodes: List<LibraryEpisode> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val isSeries: Boolean
        get() = episodes.size > 1 || episodes.any { it.episode != null }
}

/**
 * Lightweight, atomic JSON-backed media library store (zero KSP/Room overhead).
 * Groups multi-episode anime/series cleanly into single poster cards.
 */
class MediaLibraryStore(
    private val storageFile: File,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }
    private val lock = Any()
    private var cachedItems: MutableMap<String, LibraryMediaItem> = loadFromDisk().toMutableMap()

    fun getAll(): List<LibraryMediaItem> = synchronized(lock) {
        cachedItems.values.sortedByDescending { it.updatedAtMs }
    }

    fun searchAndFilter(
        query: String,
        category: MediaCategory?,
    ): List<LibraryMediaItem> = synchronized(lock) {
        val q = query.trim().lowercase()
        cachedItems.values
            .asSequence()
            .filter { item -> category == null || item.category == category }
            .filter { item ->
                q.isEmpty() ||
                    item.title.lowercase().contains(q) ||
                    item.originalTitle.lowercase().contains(q) ||
                    item.episodes.any { it.fileName.lowercase().contains(q) }
            }
            .sortedByDescending { it.updatedAtMs }
            .toList()
    }

    fun upsertEpisode(
        metadata: ScrapedMetadata,
        episode: LibraryEpisode,
    ) = synchronized(lock) {
        val key = "${metadata.source}:${metadata.externalId}:${metadata.title.lowercase()}"
        val existing = cachedItems[key]
        val mergedEpisodes = buildList {
            existing?.episodes?.filterNot { it.id == episode.id }?.let(this::addAll)
            add(episode)
        }.sortedWith(
            compareBy<LibraryEpisode>(
                { it.season ?: 1 },
                { it.episode ?: Int.MAX_VALUE },
                { it.fileName.lowercase() },
            ),
        )

        val mergedItem = LibraryMediaItem(
            groupKey = key,
            title = metadata.title.ifBlank { existing?.title.orEmpty() },
            originalTitle = metadata.originalTitle.ifBlank { existing?.originalTitle.orEmpty() },
            overview = metadata.overview.ifBlank { existing?.overview.orEmpty() },
            posterUrl = metadata.posterUrl ?: existing?.posterUrl,
            backdropUrl = metadata.backdropUrl ?: existing?.backdropUrl,
            rating = metadata.rating ?: existing?.rating,
            year = metadata.year ?: existing?.year,
            category = if (metadata.category != MediaCategory.UNKNOWN) metadata.category else existing?.category ?: MediaCategory.UNKNOWN,
            sourceLabel = when (metadata.source) {
                "bangumi" -> "Bangumi"
                "tmdb" -> "TMDB"
                else -> "本地识别"
            },
            episodes = mergedEpisodes,
            updatedAtMs = System.currentTimeMillis(),
        )
        cachedItems[key] = mergedItem
        persistToDisk()
    }

    fun removeItem(groupKey: String) = synchronized(lock) {
        cachedItems.remove(groupKey)
        persistToDisk()
    }

    /**
     * Replaces an item's scraped metadata (after manual user correction) while preserving
     * and merging episodes if the target groupKey already exists in the library.
     */
    fun replaceMetadata(oldGroupKey: String, metadata: ScrapedMetadata) = synchronized(lock) {
        val existing = cachedItems.remove(oldGroupKey) ?: return@synchronized
        val newKey = "${metadata.source}:${metadata.externalId}:${metadata.title.lowercase()}"
        val targetExisting = cachedItems[newKey]
        val mergedEpisodes = buildList {
            targetExisting?.episodes?.let(this::addAll)
            existing.episodes.forEach { ep ->
                if (none { it.id == ep.id }) add(ep)
            }
        }.sortedWith(
            compareBy<LibraryEpisode>(
                { it.season ?: 1 },
                { it.episode ?: Int.MAX_VALUE },
                { it.fileName.lowercase() },
            ),
        )
        val updated = existing.copy(
            groupKey = newKey,
            title = metadata.title.ifBlank { targetExisting?.title ?: existing.title },
            originalTitle = metadata.originalTitle.ifBlank { targetExisting?.originalTitle.orEmpty() },
            overview = metadata.overview.ifBlank { targetExisting?.overview.orEmpty() },
            posterUrl = metadata.posterUrl ?: targetExisting?.posterUrl,
            backdropUrl = metadata.backdropUrl ?: targetExisting?.backdropUrl,
            rating = metadata.rating ?: targetExisting?.rating,
            year = metadata.year ?: targetExisting?.year,
            category = if (metadata.category != MediaCategory.UNKNOWN) metadata.category else targetExisting?.category ?: existing.category,
            sourceLabel = when (metadata.source) {
                "bangumi" -> "Bangumi"
                "tmdb" -> "TMDB"
                else -> "手动修正"
            },
            episodes = mergedEpisodes,
            updatedAtMs = System.currentTimeMillis(),
        )
        cachedItems[newKey] = updated
        persistToDisk()
    }

    fun clear() = synchronized(lock) {
        cachedItems.clear()
        persistToDisk()
    }

    private fun loadFromDisk(): Map<String, LibraryMediaItem> {
        if (!storageFile.exists()) return emptyMap()
        return runCatching {
            val raw = storageFile.readText()
            val list = json.decodeFromString<List<LibraryMediaItem>>(raw)
            list.associateBy { it.groupKey }
        }.getOrDefault(emptyMap())
    }

    private fun persistToDisk() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(json.encodeToString(cachedItems.values.toList()))
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
