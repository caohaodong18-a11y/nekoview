package io.nekoview.player.core.cloud

data class CloudFileEntry(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val updatedAtMs: Long = 0L,
    val thumbnailUrl: String? = null,
    val parentId: String = "0",
)

data class PlaybackStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val userAgent: String? = null,
    val expiresAtMs: Long = 0L,
    val fallbackUrls: List<String> = emptyList(),
    val providerId: String = "",
    val knownSizeBytes: Long = -1L,
)

interface CloudProvider {
    val providerId: String
    val displayName: String
    val isAuthenticated: Boolean

    suspend fun listDirectory(folderId: String = "0", page: Int = 1, pageSize: Int = 100): Result<List<CloudFileEntry>>
    suspend fun resolvePlaybackStream(fileId: String): Result<PlaybackStream>
    fun logout()
}
