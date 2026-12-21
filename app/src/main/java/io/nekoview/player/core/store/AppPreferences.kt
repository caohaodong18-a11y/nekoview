package io.nekoview.player.core.store

import android.content.Context
import io.nekoview.player.core.cloud.WebDavConfig
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class WatchHistoryItem(
    val id: String,
    val title: String,
    val uri: String,
    val sourceType: String, // "local" | "quark" | "baidu" | "thunder" | "webdav" | "url"
    val fileRef: String? = null,
    val parentFolderId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

enum class ThemeMode(val id: String, val label: String) {
    AUTO("auto", "跟随系统"),
    DARK("dark", "暗夜特刊"),
    LIGHT("light", "白昼潮报");

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: DARK
    }
}

enum class AccentPalettePreset(
    val id: String,
    val label: String,
    val darkPrimaryArgb: Int,
    val darkSecondaryArgb: Int,
    val lightPrimaryArgb: Int,
    val lightSecondaryArgb: Int,
) {
    ZINE_ACID(
        id = "zine_acid",
        label = "酸黄潮牌",
        darkPrimaryArgb = 0xFFE8FF3B.toInt(),
        darkSecondaryArgb = 0xFFFF2E88.toInt(),
        lightPrimaryArgb = 0xFFFF3B30.toInt(),
        lightSecondaryArgb = 0xFF2563EB.toInt(),
    ),
    NEKO_CYBER(
        id = "neko_cyber",
        label = "赛博猫耳",
        darkPrimaryArgb = 0xFF00F0FF.toInt(),
        darkSecondaryArgb = 0xFFFF4D94.toInt(),
        lightPrimaryArgb = 0xFF0088CC.toInt(),
        lightSecondaryArgb = 0xFFE11D74.toInt(),
    ),
    REBEL_RED(
        id = "rebel_red",
        label = "反叛红黑",
        darkPrimaryArgb = 0xFFFF2A4B.toInt(),
        darkSecondaryArgb = 0xFFFFD60A.toInt(),
        lightPrimaryArgb = 0xFFD90429.toInt(),
        lightSecondaryArgb = 0xFF111111.toInt(),
    ),
    MATCHA_POP(
        id = "matcha_pop",
        label = "抹茶蜜桃",
        darkPrimaryArgb = 0xFF5CF28E.toInt(),
        darkSecondaryArgb = 0xFFFF8A5B.toInt(),
        lightPrimaryArgb = 0xFF16A34A.toInt(),
        lightSecondaryArgb = 0xFFEA580C.toInt(),
    ),
    CUSTOM(
        id = "custom",
        label = "自定义色系",
        darkPrimaryArgb = 0xFFE8FF3B.toInt(),
        darkSecondaryArgb = 0xFFFF2E88.toInt(),
        lightPrimaryArgb = 0xFFFF3B30.toInt(),
        lightSecondaryArgb = 0xFF2563EB.toInt(),
    );

    companion object {
        fun fromId(id: String?): AccentPalettePreset = entries.firstOrNull { it.id == id } ?: ZINE_ACID
    }
}

enum class ToneMappingMode(val id: String, val label: String, val description: String) {
    SPLINE("spline", "Spline", "高光与中间调最均衡，libplacebo 推荐默认"),
    ST2094_10("st2094-10", "ST.2094-10", "杜比视界同源动态曲线，电影立体感与暗部层次出众"),
    ST2094_40("st2094-40", "ST.2094-40", "HDR10+ 逐场景动态映射，高亮通透不发灰"),
    BT2446A("bt.2446a", "BT.2446a", "高光滚降自然，适合经典 HDR 电影"),
    HABLE("hable", "Hable", "暗部柔和提亮，适合偏暗观看环境"),
    AUTO("auto", "自动", "由 libplacebo 智能选择 HDR/DV 色调映射");

    companion object {
        fun fromId(id: String?): ToneMappingMode = entries.firstOrNull { it.id == id } ?: SPLINE
    }
}

enum class SdrOutputMode(val id: String, val label: String, val shortLabel: String, val description: String) {
    NATIVE_PASSTHROUGH(
        id = "native_passthrough",
        label = "原生色域直通（推荐）",
        shortLabel = "原彩直通",
        description = "Vulkan 色彩空间原样直通，彻底消除双重缩色域，色彩最直接通透",
    ),
    CINEMA_BT1886(
        id = "cinema_bt1886",
        label = "影院 BT.1886 深邃黑位",
        shortLabel = "BT.1886",
        description = "广电/影院参考暗场曲线，黑位沉稳有层次不发灰，适合暗房看电影",
    ),
    INVERSE_HDR(
        id = "inverse_hdr",
        label = "SDR→HDR 高光扩展（实验）",
        shortLabel = "拟HDR扩展",
        description = "BT.2446a 逆向扩展并按屏幕硬件智能分流：EDR 屏走 PQ、硬件 HDR 屏走 HLG、普通屏 P3 直出，黑位不发灰",
    );

    companion object {
        fun fromId(id: String?): SdrOutputMode = entries.firstOrNull { it.id == id } ?: NATIVE_PASSTHROUGH
    }
}

enum class HdrOutputMode(val id: String, val label: String, val description: String) {
    P3_BRIGHT(
        id = "p3_bright",
        label = "P3 广色域 HDR 增强（推荐）",
        description = "仅对 HDR 片源生效：10-bit P3 + 动态立体感重构 + 99.8% 防压黑，平板最通透",
    ),
    P3_CINEMA(
        id = "p3_cinema",
        label = "P3 暗房影院参考",
        description = "仅对 HDR 片源生效：203 nit 暗房参考标准，适合全黑关灯环境原味观影",
    ),
    HDR_PASSTHROUGH(
        id = "hdr_passthrough",
        label = "原生 HDR 直通（按屏智能路由）",
        description = "仅对 HDR 片源生效：EDR 屏走 PQ、硬件 HDR 屏走 HLG，真实峰值映射防假 10000 nit 压灰",
    );

    companion object {
        fun fromId(id: String?): HdrOutputMode = entries.firstOrNull { it.id == id } ?: P3_BRIGHT
    }
}

enum class DebandMode(val id: String, val label: String, val shortLabel: String, val description: String) {
    AUTO(
        id = "auto",
        label = "智能按位深（推荐）",
        shortLabel = "智能",
        description = "8-bit 自动 1 轮高效去色带，10-bit 原盘自动关闭保留微纹理",
    ),
    ON(
        id = "on",
        label = "强制开启（2轮）",
        shortLabel = "强开",
        description = "所有片源均运行 2 轮全屏 GPU 去色带",
    ),
    OFF(
        id = "off",
        label = "关闭",
        shortLabel = "关",
        description = "完全关闭去色带，零额外着色器开销",
    );

    companion object {
        fun fromId(id: String?): DebandMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class VideoQualityProfile(val id: String, val label: String, val description: String) {
    PERFORMANCE(
        id = "performance",
        label = "省电流畅",
        description = "spline36 + Hermite 轻量回缩 + 抖动，低温长续航",
    ),
    BALANCED_HQ(
        id = "balanced_hq",
        label = "均衡高画质",
        description = "spline36(Sigmoid抗振铃) + SSimDownscaler 无损回缩 + 感知色域（默认推荐）",
    ),
    REFERENCE(
        id = "reference",
        label = "发烧参考级",
        description = "EWA Lanczos Sharp + SSimDownscaler + Fruit 蓝噪点抖动（4K 满血稳帧）",
    );

    companion object {
        fun fromId(id: String?): VideoQualityProfile = entries.firstOrNull { it.id == id } ?: BALANCED_HQ
    }
}

enum class ThunderStreamMode(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    ORIGINAL_FILE(
        id = "original_file",
        label = "无损原盘直链",
        shortLabel = "原盘直链",
        description = "直接拉取云盘原始文件（web_content_link），100% 无损画质，配 AIMD 防风控加速",
    ),
    VOD_HIGH_SPEED(
        id = "vod_high_speed",
        label = "官方高速点播流（10 MB/s）",
        shortLabel = "高速点播",
        description = "优先走迅雷 VIP 离线点播专网最高画质（与官方 App 同源，4 并发即飙 10 MB/s 零 503）；无转码流时自动回退原盘",
    );

    companion object {
        fun fromId(id: String?): ThunderStreamMode = entries.firstOrNull { it.id == id } ?: ORIGINAL_FILE
    }
}

class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences("nekoview_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    var quarkCookie: String
        get() = prefs.getString(KEY_QUARK_COOKIE, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_QUARK_COOKIE, value.trim()).apply() }

    var baiduCookie: String
        get() = prefs.getString(KEY_BAIDU_COOKIE, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_BAIDU_COOKIE, value.trim()).apply() }

    var thunderSessionJson: String
        get() = prefs.getString(KEY_THUNDER_SESSION, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_THUNDER_SESSION, value.trim()).apply() }

    var webDavConfig: WebDavConfig
        get() = WebDavConfig(
            serverUrl = prefs.getString(KEY_WEBDAV_URL, "").orEmpty(),
            username = prefs.getString(KEY_WEBDAV_USER, "").orEmpty(),
            password = prefs.getString(KEY_WEBDAV_PASS, "").orEmpty(),
        )
        set(value) {
            prefs.edit()
                .putString(KEY_WEBDAV_URL, value.serverUrl.trim())
                .putString(KEY_WEBDAV_USER, value.username.trim())
                .putString(KEY_WEBDAV_PASS, value.password)
                .apply()
        }

    var tmdbCredential: String
        get() = prefs.getString(KEY_TMDB_CRED, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_TMDB_CRED, value.trim()).apply() }

    var defaultAnime4K: Anime4KPreset
        get() = Anime4KPreset.fromId(prefs.getString(KEY_ANIME4K_PRESET, Anime4KPreset.OFF.id))
        set(value) { prefs.edit().putString(KEY_ANIME4K_PRESET, value.id).apply() }

    var autoAnime4KForAnime: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ANIME4K, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_ANIME4K, value).apply() }

    var chromaUpscaler: ChromaUpscaler
        get() {
            val saved = prefs.getString(KEY_CHROMA_UPSCALER, null)
            if (saved != null) return ChromaUpscaler.fromId(saved)
            return if (prefs.getBoolean(KEY_KRIG_BILATERAL, false)) {
                ChromaUpscaler.KRIG_BILATERAL
            } else {
                ChromaUpscaler.CFL_PREDICTION
            }
        }
        set(value) {
            prefs.edit()
                .putString(KEY_CHROMA_UPSCALER, value.id)
                .putBoolean(KEY_KRIG_BILATERAL, value == ChromaUpscaler.KRIG_BILATERAL)
                .apply()
        }

    var customShaderPath: String
        get() = prefs.getString(KEY_CUSTOM_SHADER, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_CUSTOM_SHADER, value.trim()).apply() }

    var frameRateTarget: FrameRateTarget
        get() = FrameRateTarget.fromId(prefs.getString(KEY_FRAME_RATE_TARGET, FrameRateTarget.MATCH_SOURCE.id))
        set(value) { prefs.edit().putString(KEY_FRAME_RATE_TARGET, value.id).apply() }

    /**
     * Parallel HTTP Range chunks for cloud drives (1 = direct passthrough, 4/6/8/12 = accelerated).
     * Safely migrates legacy 16-thread values back down to 8 to avoid triggering Xunlei penalty throttling.
     */
    var proxyConcurrency: Int
        get() {
            val saved = prefs.getInt(KEY_PROXY_CONCURRENCY, 8)
            return if (saved > 12) 8 else saved.coerceIn(1, 12)
        }
        set(value) { prefs.edit().putInt(KEY_PROXY_CONCURRENCY, value.coerceIn(1, 12)).apply() }

    var thunderStreamMode: ThunderStreamMode
        get() = ThunderStreamMode.fromId(prefs.getString(KEY_THUNDER_STREAM_MODE, ThunderStreamMode.ORIGINAL_FILE.id))
        set(value) { prefs.edit().putString(KEY_THUNDER_STREAM_MODE, value.id).apply() }

    var autoMatchCloudSubtitles: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SUB, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SUB, value).apply() }

    var useGpuNext: Boolean
        get() = prefs.getBoolean(KEY_USE_GPU_NEXT, true)
        set(value) { prefs.edit().putBoolean(KEY_USE_GPU_NEXT, value).apply() }

    var useHardwareDecoding: Boolean
        get() = prefs.getBoolean(KEY_HWDEC, true)
        set(value) { prefs.edit().putBoolean(KEY_HWDEC, value).apply() }

    var toneMapping: ToneMappingMode
        get() = ToneMappingMode.fromId(prefs.getString(KEY_TONE_MAPPING, ToneMappingMode.SPLINE.id))
        set(value) { prefs.edit().putString(KEY_TONE_MAPPING, value.id).apply() }

    var hdrOutputMode: HdrOutputMode
        get() = HdrOutputMode.fromId(prefs.getString(KEY_HDR_OUTPUT_MODE, HdrOutputMode.P3_BRIGHT.id))
        set(value) { prefs.edit().putString(KEY_HDR_OUTPUT_MODE, value.id).apply() }

    var sdrOutputMode: SdrOutputMode
        get() = SdrOutputMode.fromId(prefs.getString(KEY_SDR_OUTPUT_MODE, SdrOutputMode.NATIVE_PASSTHROUGH.id))
        set(value) { prefs.edit().putString(KEY_SDR_OUTPUT_MODE, value.id).apply() }

    var hdrContrastRecovery: Float
        get() = prefs.getFloat(KEY_HDR_CONTRAST_RECOVERY, 0.35f).coerceIn(0f, 1.0f)
        set(value) { prefs.edit().putFloat(KEY_HDR_CONTRAST_RECOVERY, value.coerceIn(0f, 1.0f)).apply() }

    var videoQualityProfile: VideoQualityProfile
        get() = VideoQualityProfile.fromId(prefs.getString(KEY_VIDEO_QUALITY_PROFILE, VideoQualityProfile.BALANCED_HQ.id))
        set(value) { prefs.edit().putString(KEY_VIDEO_QUALITY_PROFILE, value.id).apply() }

    var debandMode: DebandMode
        get() {
            val saved = prefs.getString(KEY_DEBAND_MODE, null)
            if (saved != null) return DebandMode.fromId(saved)
            return if (prefs.getBoolean(KEY_ENABLE_DEBAND, true)) DebandMode.AUTO else DebandMode.OFF
        }
        set(value) {
            prefs.edit()
                .putString(KEY_DEBAND_MODE, value.id)
                .putBoolean(KEY_ENABLE_DEBAND, value != DebandMode.OFF)
                .apply()
        }

    var videoContrast: Int
        get() = prefs.getInt(KEY_VIDEO_CONTRAST, 0).coerceIn(-25, 25)
        set(value) { prefs.edit().putInt(KEY_VIDEO_CONTRAST, value.coerceIn(-25, 25)).apply() }

    var videoSaturation: Int
        get() = prefs.getInt(KEY_VIDEO_SATURATION, 0).coerceIn(-25, 25)
        set(value) { prefs.edit().putInt(KEY_VIDEO_SATURATION, value.coerceIn(-25, 25)).apply() }

    var videoGamma: Int
        get() = prefs.getInt(KEY_VIDEO_GAMMA, 0).coerceIn(-25, 25)
        set(value) { prefs.edit().putInt(KEY_VIDEO_GAMMA, value.coerceIn(-25, 25)).apply() }

    var videoSharpen: Float
        get() = prefs.getFloat(KEY_VIDEO_SHARPEN, 0f).coerceIn(0f, 1.0f)
        set(value) { prefs.edit().putFloat(KEY_VIDEO_SHARPEN, value.coerceIn(0f, 1.0f)).apply() }

    var nightAudioBoost: Boolean
        get() = prefs.getBoolean(KEY_NIGHT_AUDIO, false)
        set(value) { prefs.edit().putBoolean(KEY_NIGHT_AUDIO, value).apply() }

    var subtitleScale: Double
        get() = prefs.getFloat(KEY_SUB_SCALE, 1.0f).toDouble()
        set(value) { prefs.edit().putFloat(KEY_SUB_SCALE, value.toFloat().coerceIn(0.5f, 2.0f)).apply() }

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

    var showMiniPerfOverlay: Boolean
        get() = prefs.getBoolean(KEY_MINI_PERF_OVERLAY, false)
        set(value) { prefs.edit().putBoolean(KEY_MINI_PERF_OVERLAY, value).apply() }

    var themeMode: ThemeMode
        get() = ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, ThemeMode.DARK.id))
        set(value) { prefs.edit().putString(KEY_THEME_MODE, value.id).apply() }

    var accentPreset: AccentPalettePreset
        get() = AccentPalettePreset.fromId(prefs.getString(KEY_ACCENT_PRESET, AccentPalettePreset.ZINE_ACID.id))
        set(value) { prefs.edit().putString(KEY_ACCENT_PRESET, value.id).apply() }

    var customPrimaryArgb: Int
        get() = prefs.getInt(KEY_CUSTOM_PRIMARY, AccentPalettePreset.ZINE_ACID.darkPrimaryArgb)
        set(value) { prefs.edit().putInt(KEY_CUSTOM_PRIMARY, value).apply() }

    var customSecondaryArgb: Int
        get() = prefs.getInt(KEY_CUSTOM_SECONDARY, AccentPalettePreset.ZINE_ACID.darkSecondaryArgb)
        set(value) { prefs.edit().putInt(KEY_CUSTOM_SECONDARY, value).apply() }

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
        private const val KEY_BAIDU_COOKIE = "baidu_cookie"
        private const val KEY_THUNDER_SESSION = "thunder_session_json"
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USER = "webdav_user"
        private const val KEY_WEBDAV_PASS = "webdav_pass"
        private const val KEY_TMDB_CRED = "tmdb_credential"
        private const val KEY_ANIME4K_PRESET = "anime4k_preset"
        private const val KEY_AUTO_ANIME4K = "auto_anime4k_for_anime"
        private const val KEY_KRIG_BILATERAL = "enable_krig_bilateral"
        private const val KEY_CHROMA_UPSCALER = "chroma_upscaler"
        private const val KEY_CUSTOM_SHADER = "custom_shader_path"
        private const val KEY_FRAME_RATE_TARGET = "frame_rate_target"
        private const val KEY_PROXY_CONCURRENCY = "proxy_concurrency"
        private const val KEY_THUNDER_STREAM_MODE = "thunder_stream_mode"
        private const val KEY_AUTO_SUB = "auto_match_cloud_sub"
        private const val KEY_USE_GPU_NEXT = "use_gpu_next"
        private const val KEY_HWDEC = "use_hwdec"
        private const val KEY_TONE_MAPPING = "tone_mapping_mode"
        private const val KEY_HDR_OUTPUT_MODE = "hdr_output_mode"
        private const val KEY_SDR_OUTPUT_MODE = "sdr_output_mode"
        private const val KEY_HDR_CONTRAST_RECOVERY = "hdr_contrast_recovery"
        private const val KEY_VIDEO_QUALITY_PROFILE = "video_quality_profile"
        private const val KEY_ENABLE_DEBAND = "enable_deband"
        private const val KEY_DEBAND_MODE = "deband_mode"
        private const val KEY_VIDEO_CONTRAST = "video_contrast"
        private const val KEY_VIDEO_SATURATION = "video_saturation"
        private const val KEY_VIDEO_GAMMA = "video_gamma"
        private const val KEY_VIDEO_SHARPEN = "video_sharpen"
        private const val KEY_NIGHT_AUDIO = "night_audio_boost"
        private const val KEY_SUB_SCALE = "subtitle_scale"
        private const val KEY_SUB_LANG = "preferred_sub_lang"
        private const val KEY_AUDIO_LANG = "preferred_audio_lang"
        private const val KEY_FONTS_DIR = "custom_fonts_dir"
        private const val KEY_SHOW_STATS = "show_stats_by_default"
        private const val KEY_MINI_PERF_OVERLAY = "show_mini_perf_overlay"
        private const val KEY_THEME_MODE = "ui_theme_mode"
        private const val KEY_ACCENT_PRESET = "ui_accent_preset"
        private const val KEY_CUSTOM_PRIMARY = "ui_custom_primary_argb"
        private const val KEY_CUSTOM_SECONDARY = "ui_custom_secondary_argb"
        private const val KEY_HISTORY = "watch_history_v2"
        private const val MAX_HISTORY_ITEMS = 60
    }
}
