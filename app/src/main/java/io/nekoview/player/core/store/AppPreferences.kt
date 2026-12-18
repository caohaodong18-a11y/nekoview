package io.nekoview.player.core.store

import android.content.Context
import io.nekoview.player.core.shaders.Anime4KPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class WatchHistoryItem(
    val id: String,
    val title: String,
    val uri: String,
    val sourceType: String, // "local" | "quark" | "url"
    val quarkFileId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences("nekoview_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    var quarkCookie: String
        get() = prefs.getString(KEY_QUARK_COOKIE, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_QUARK_COOKIE, value.trim()).apply() }

    var defaultAnime4K: Anime4KPreset
        get() = Anime4KPreset.fromId(prefs.getString(KEY_ANIME4K_PRESET, Anime4KPreset.OFF.id))
        set(value) { prefs.edit().putString(KEY_ANIME4K_PRESET, value.id).apply() }

    var autoAnime4KForAnime: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ANIME4K, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_ANIME4K, value).apply() }

    var useGpuNext: Boolean
        get() = prefs.getBoolean(KEY_USE_GPU_NEXT, true)
        set(value) { prefs.edit().putBoolean(KEY_USE_GPU_NEXT, value).apply() }

    var useHardwareDecoding: Boolean
        get() = prefs.getBoolean(KEY_HWDEC, true)
        set(value) { prefs.edit().putBoolean(KEY_HWDEC, value).apply() }

    var preferredSubLang: String
        get() = prefs.getString(KEY_SUB_LANG, "zh,chi,zho,chs,cht,eng").orEmpty()
        set(value) { prefs.edit().putString(KEY_SUB_LANG, value).apply() }

    var preferredAudioLang: String
        get() = prefs.getString(KEY_AUDIO_LANG, "jpn,ja,chi,zho,zh,eng,en").orEmpty()
        set(value) { prefs.edit().putString(KEY_AUDIO_LANG, value).apply() }

    var customFontsDir: String
        get() = prefs.getString(KEY_FONTS_DIR, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_FONTS_DIR, value.trim()).apply() }

    var showStatsByDefault: Boolean
        get() = prefs.getBoolean(KEY_SHOW_STATS, false)
        set(value) { prefs.edit().putBoolean(KEY_SHOW_STATS, value).apply() }

    fun getWatchHistory(): List<WatchHistoryItem> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<WatchHistoryItem>>(raw) }
            .getOrDefault(emptyList())
            .sortedByDescending { it.updatedAtMs }
    }

    fun getSavedPosition(id: String): Long =
        getWatchHistory().firstOrNull { it.id == id }?.positionMs ?: 0L

    fun upsertWatchHistory(item: WatchHistoryItem) {
        val current = getWatchHistory().toMutableList()
        current.removeAll { it.id == item.id }
        current.add(0, item.copy(updatedAtMs = System.currentTimeMillis()))
        val trimmed = current.take(MAX_HISTORY_ITEMS)
        prefs.edit().putString(KEY_HISTORY, json.encodeToString(trimmed)).apply()
    }

    fun clearWatchHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    companion object {
        private const val KEY_QUARK_COOKIE = "quark_cookie"
        private const val KEY_ANIME4K_PRESET = "anime4k_preset"
        private const val KEY_AUTO_ANIME4K = "auto_anime4k_for_anime"
        private const val KEY_USE_GPU_NEXT = "use_gpu_next"
        private const val KEY_HWDEC = "use_hwdec"
        private const val KEY_SUB_LANG = "preferred_sub_lang"
        private const val KEY_AUDIO_LANG = "preferred_audio_lang"
        private const val KEY_FONTS_DIR = "custom_fonts_dir"
        private const val KEY_SHOW_STATS = "show_stats_by_default"
        private const val KEY_HISTORY = "watch_history_v1"
        private const val MAX_HISTORY_ITEMS = 40
    }
}
