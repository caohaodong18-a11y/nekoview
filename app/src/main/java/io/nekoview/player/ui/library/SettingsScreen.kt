package io.nekoview.player.ui.library

import android.hardware.display.DisplayManager
import android.view.Display
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nekoview.player.BuildConfig
import io.nekoview.player.core.cloud.WebDavConfig
import io.nekoview.player.core.engine.DisplayHdrProfile
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.shaders.ShaderGroup
import io.nekoview.player.core.store.AccentPalettePreset
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.SdrOutputMode
import io.nekoview.player.core.store.ThemeMode
import io.nekoview.player.core.store.ThunderStreamMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
import io.nekoview.player.ui.theme.StickerBadge
import io.nekoview.player.ui.theme.StickerCard
import io.nekoview.player.ui.theme.ZineCanvasBackground
import io.nekoview.player.ui.theme.ZineTheme
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsCategory(
    val tag: String,
    val title: String,
    val icon: ImageVector,
) {
    APPEARANCE("PALETTE", "外观与主题", Icons.Rounded.Palette),
    VIDEO_SHADERS("SHADER", "画质、超分与色度", Icons.Rounded.AutoAwesome),
    COLOR_HDR("COLOR", "SDR / HDR 色彩", Icons.Rounded.ColorLens),
    PLAYBACK_AUDIO("PLAY", "播放、刷新率与音效", Icons.Rounded.Speed),
    CLOUD_SCRAPER("CLOUD", "网盘、字幕与刮削", Icons.Rounded.CloudQueue),
    DATA_ABOUT("DATA", "数据与关于", Icons.Rounded.Info),
}

@Composable
fun SettingsScreen(
    isTablet: Boolean,
    preferences: AppPreferences,
    onThemeChanged: () -> Unit,
    onHistoryCleared: () -> Unit,
    onLibraryCleared: () -> Unit,
    onPresetChanged: () -> Unit,
    onThunderStreamModeChanged: () -> Unit = {},
) {
    val c = ZineTheme.colors
    var tabletSelected by remember { mutableStateOf(SettingsCategory.VIDEO_SHADERS) }
    var mobileSelected by remember { mutableStateOf<SettingsCategory?>(null) }

    var themeMode by remember { mutableStateOf(preferences.themeMode) }
    var accentPreset by remember { mutableStateOf(preferences.accentPreset) }
    var customPrimaryArgb by remember { mutableIntStateOf(preferences.customPrimaryArgb) }
    var customSecondaryArgb by remember { mutableIntStateOf(preferences.customSecondaryArgb) }

    var defaultPreset by remember { mutableStateOf(preferences.defaultAnime4K) }
    var autoAnime4K by remember { mutableStateOf(preferences.autoAnime4KForAnime) }
    var chromaUpscaler by remember { mutableStateOf(preferences.chromaUpscaler) }
    var customShaderPath by remember { mutableStateOf(preferences.customShaderPath) }
    var frameRateTarget by remember { mutableStateOf(preferences.frameRateTarget) }
    var proxyConcurrency by remember { mutableIntStateOf(preferences.proxyConcurrency) }
    var thunderStreamMode by remember { mutableStateOf(preferences.thunderStreamMode) }
    var autoCloudSub by remember { mutableStateOf(preferences.autoMatchCloudSubtitles) }
    var useGpuNext by remember { mutableStateOf(preferences.useGpuNext) }
    var hwdec by remember { mutableStateOf(preferences.useHardwareDecoding) }
    var videoQualityProfile by remember { mutableStateOf(preferences.videoQualityProfile) }
    var debandMode by remember { mutableStateOf(preferences.debandMode) }
    var sdrOutputMode by remember { mutableStateOf(preferences.sdrOutputMode) }
    var hdrOutputMode by remember { mutableStateOf(preferences.hdrOutputMode) }
    var hdrContrastRecovery by remember { mutableFloatStateOf(preferences.hdrContrastRecovery) }
    var toneMapping by remember { mutableStateOf(preferences.toneMapping) }
    var nightAudio by remember { mutableStateOf(preferences.nightAudioBoost) }
    var showStats by remember { mutableStateOf(preferences.showStatsByDefault) }
    var showMiniPerf by remember { mutableStateOf(preferences.showMiniPerfOverlay) }
    var subLang by remember { mutableStateOf(preferences.preferredSubLang) }
    var fontDir by remember { mutableStateOf(preferences.customFontsDir) }
    var tmdbCred by remember { mutableStateOf(preferences.tmdbCredential) }

    val initialDav = remember { preferences.webDavConfig }
    var davUrl by remember { mutableStateOf(initialDav.serverUrl) }
    var davUser by remember { mutableStateOf(initialDav.username) }
    var davPass by remember { mutableStateOf(initialDav.password) }
    var davSavedTip by remember { mutableStateOf("") }

    val customSwatches = remember {
        listOf(
            0xFFE8FF3B.toInt(), // Acid Yellow
            0xFFFF2E88.toInt(), // Cyber Pink
            0xFF00F0FF.toInt(), // Electric Cyan
            0xFFFF3B30.toInt(), // Street Red
            0xFF2563EB.toInt(), // Cobalt Blue
            0xFF5CF28E.toInt(), // Matcha Neon
            0xFFFF8A5B.toInt(), // Peach Pop
            0xFFA855F7.toInt(), // Neon Violet
            0xFFFFD60A.toInt(), // Taxi Gold
            0xFF14B8A6.toInt(), // Teal Ink
            0xFFF97316.toInt(), // Tangerine
            0xFFEC4899.toInt(), // Bubblegum
        )
    }

    fun accentFor(cat: SettingsCategory): Color = when (cat) {
        SettingsCategory.APPEARANCE -> c.accentPrimary
        SettingsCategory.VIDEO_SHADERS -> c.accentCyan
        SettingsCategory.COLOR_HDR -> c.accentSecondary
        SettingsCategory.PLAYBACK_AUDIO -> c.accentPrimary
        SettingsCategory.CLOUD_SCRAPER -> c.accentCyan
        SettingsCategory.DATA_ABOUT -> c.accentSecondary
    }

    fun summaryFor(cat: SettingsCategory): String = when (cat) {
        SettingsCategory.APPEARANCE -> "${themeMode.label} · ${accentPreset.label}"
        SettingsCategory.VIDEO_SHADERS ->
            "${videoQualityProfile.label} · ${chromaUpscaler.shortLabel} · ${debandMode.shortLabel}去带"
        SettingsCategory.COLOR_HDR ->
            "SDR ${sdrOutputMode.shortLabel} · HDR ${toneMapping.label}"
        SettingsCategory.PLAYBACK_AUDIO ->
            "${frameRateTarget.shortLabel} · ${if (hwdec) "硬解" else "软解"}${if (nightAudio) " · 夜间响度" else ""}"
        SettingsCategory.CLOUD_SCRAPER -> {
            val threadStr = if (proxyConcurrency <= 1) "直连" else "${proxyConcurrency}线程"
            val thunderStr = "迅雷${thunderStreamMode.shortLabel}"
            "$threadStr · $thunderStr"
        }
        SettingsCategory.DATA_ABOUT -> "v${BuildConfig.VERSION_NAME} · V1/V2/V3 签名"
    }

    BackHandler(enabled = !isTablet && mobileSelected != null) {
        mobileSelected = null
    }

    val renderDetail: @Composable (SettingsCategory) -> Unit = { category ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = if (isTablet) 24.dp else 18.dp,
                vertical = if (isTablet) 20.dp else 14.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!isTablet) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(onClick = { mobileSelected = null }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回分类",
                                tint = c.inkPrimary,
                            )
                        }
                        StickerBadge(
                            label = category.tag,
                            bgColor = accentFor(category),
                            contentColor = Color(0xFF0D0E12),
                            tiltDegrees = -2f,
                        )
                        Text(
                            text = category.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Black,
                            color = c.inkPrimary,
                        )
                    }
                }
            } else {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StickerBadge(
                            label = category.tag,
                            bgColor = accentFor(category),
                            contentColor = Color(0xFF0D0E12),
                            tiltDegrees = -2f,
                        )
                        Column {
                            Text(
                                text = category.title,
                                style = MaterialTheme.typography.headlineSmall.copy(fontStyle = FontStyle.Italic),
                                fontWeight = FontWeight.Black,
                                color = c.inkPrimary,
                            )
                            Text(
                                text = summaryFor(category),
                                style = MaterialTheme.typography.labelSmall,
                                color = c.inkMuted,
                            )
                        }
                    }
                }
            }

            when (category) {
                SettingsCategory.APPEARANCE -> {
                    item {
                        SettingsStickerSection(
                            tag = "THEME",
                            title = "明暗模式与撞色系",
                            accent = c.accentPrimary,
                        ) {
                            Text(
                                "明暗模式（白天手账纸 / 暗夜放映房）",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.inkSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThemeMode.entries.forEach { mode ->
                                    StickerChoiceChip(
                                        modifier = Modifier.weight(1f),
                                        label = mode.label,
                                        selected = themeMode == mode,
                                        onClick = {
                                            themeMode = mode
                                            preferences.themeMode = mode
                                            onThemeChanged()
                                        },
                                    )
                                }
                            }
                            Text(
                                "撞色系预设（支持自定义）",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.inkSecondary,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AccentPalettePreset.entries.chunked(3).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        row.forEach { preset ->
                                            StickerChoiceChip(
                                                modifier = Modifier.weight(1f),
                                                label = preset.label,
                                                selected = accentPreset == preset,
                                                onClick = {
                                                    accentPreset = preset
                                                    preferences.accentPreset = preset
                                                    onThemeChanged()
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (accentPreset == AccentPalettePreset.CUSTOM) {
                        item {
                            SettingsStickerSection(
                                tag = "HSV",
                                title = "自由调色台",
                                accent = c.accentSecondary,
                            ) {
                                Text("自定义主高亮色（点色块或滑色相）", style = MaterialTheme.typography.labelSmall, color = c.inkMuted)
                                ColorSwatchGrid(
                                    swatches = customSwatches,
                                    selectedArgb = customPrimaryArgb,
                                    onSelect = { argb ->
                                        customPrimaryArgb = argb
                                        preferences.customPrimaryArgb = argb
                                        onThemeChanged()
                                    },
                                )
                                HueSliderRow(
                                    label = "主色相",
                                    currentArgb = customPrimaryArgb,
                                    onColorPicked = { argb ->
                                        customPrimaryArgb = argb
                                        preferences.customPrimaryArgb = argb
                                        onThemeChanged()
                                    },
                                )
                                Text("自定义辅撞色", style = MaterialTheme.typography.labelSmall, color = c.inkMuted)
                                ColorSwatchGrid(
                                    swatches = customSwatches,
                                    selectedArgb = customSecondaryArgb,
                                    onSelect = { argb ->
                                        customSecondaryArgb = argb
                                        preferences.customSecondaryArgb = argb
                                        onThemeChanged()
                                    },
                                )
                                HueSliderRow(
                                    label = "辅色相",
                                    currentArgb = customSecondaryArgb,
                                    onColorPicked = { argb ->
                                        customSecondaryArgb = argb
                                        preferences.customSecondaryArgb = argb
                                        onThemeChanged()
                                    },
                                )
                            }
                        }
                    }
                }

                SettingsCategory.VIDEO_SHADERS -> {
                    item {
                        SettingsStickerSection(
                            tag = "GPU",
                            title = "渲染档位、色度上采样与去色带",
                            accent = c.accentCyan,
                        ) {
                            SwitchRow(
                                title = "libmpv gpu-next (Vulkan / libplacebo)",
                                subtitle = "开启现代 Vulkan 10-bit 渲染、广色域映射与 Compute 着色器",
                                checked = useGpuNext,
                                onCheckedChange = {
                                    useGpuNext = it
                                    preferences.useGpuNext = it
                                },
                            )
                            Text("GPU 渲染画质档位", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                            VideoQualityProfile.entries.forEach { profile ->
                                SelectableStickerRow(
                                    title = profile.label,
                                    subtitle = profile.description,
                                    selected = videoQualityProfile == profile,
                                    onClick = {
                                        videoQualityProfile = profile
                                        preferences.videoQualityProfile = profile
                                    },
                                )
                            }
                            Text(
                                "色度上采样（4:2:0 色彩边缘重建，4K/1080p 皆受益）",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.inkSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ChromaUpscaler.entries.forEach { mode ->
                                    StickerChoiceChip(
                                        modifier = Modifier.weight(1f),
                                        label = mode.shortLabel,
                                        selected = chromaUpscaler == mode,
                                        onClick = {
                                            chromaUpscaler = mode
                                            preferences.chromaUpscaler = mode
                                            onPresetChanged()
                                        },
                                    )
                                }
                            }
                            OptionDescriptionBox(
                                title = chromaUpscaler.label,
                                description = chromaUpscaler.description,
                                accent = c.accentCyan,
                            )

                            Text("暗场去色带 (GPU Deband)", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DebandMode.entries.forEach { mode ->
                                    StickerChoiceChip(
                                        modifier = Modifier.weight(1f),
                                        label = mode.shortLabel,
                                        selected = debandMode == mode,
                                        onClick = {
                                            debandMode = mode
                                            preferences.debandMode = mode
                                        },
                                    )
                                }
                            }
                            OptionDescriptionBox(
                                title = debandMode.label,
                                description = debandMode.description,
                                accent = c.accentPrimary,
                            )
                        }
                    }
                    item {
                        SettingsStickerSection(
                            tag = "UPSCALE",
                            title = "超分着色器全家桶（24 款内置）",
                            accent = c.accentPrimary,
                        ) {
                            SwitchRow(
                                title = "动漫自动启用 ArtCNN C4F16 (FP16)",
                                subtitle = "识别为番剧且默认关闭时自动开启（4K 片源自动零开销跳过）",
                                checked = autoAnime4K,
                                onCheckedChange = {
                                    autoAnime4K = it
                                    preferences.autoAnime4KForAnime = it
                                },
                            )
                            val grouped = remember { Anime4KPreset.entries.groupBy { it.group } }
                            ShaderGroup.entries.forEach { group ->
                                val presets = grouped[group].orEmpty()
                                if (presets.isEmpty()) return@forEach
                                if (group != ShaderGroup.NONE) {
                                    Text(
                                        text = group.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Black,
                                        color = c.accentSecondary,
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                }
                                presets.forEach { preset ->
                                    SelectableStickerRow(
                                        title = preset.label,
                                        subtitle = preset.description,
                                        selected = defaultPreset == preset,
                                        onClick = {
                                            defaultPreset = preset
                                            preferences.defaultAnime4K = preset
                                            onPresetChanged()
                                        },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = customShaderPath,
                                onValueChange = {
                                    customShaderPath = it
                                    preferences.customShaderPath = it
                                },
                                label = { Text("自定义外部 GLSL 路径（选填）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                SettingsCategory.COLOR_HDR -> {
                    item {
                        val view = LocalView.current
                        val context = LocalContext.current
                        val displayHdrProfile = remember(view) {
                            val activeDisplay = view.display
                                ?: context.getSystemService(DisplayManager::class.java)
                                    ?.getDisplay(Display.DEFAULT_DISPLAY)
                            DisplayHdrProfile.fromDisplay(activeDisplay)
                        }
                        SettingsStickerSection(
                            tag = "SDR",
                            title = "SDR 普通片源色彩管线（独立生效）",
                            accent = c.accentCyan,
                        ) {
                            Text(
                                "仅在播放非 HDR 片源时生效，彻底避免 HDR 参数双重缩色域导致画面发淡。",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.inkMuted,
                            )
                            Text(
                                "本机屏幕探测：${displayHdrProfile.summaryLabel()}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = c.accentCyan,
                            )
                            SdrOutputMode.entries.forEach { mode ->
                                SelectableStickerRow(
                                    title = mode.label,
                                    subtitle = mode.description,
                                    selected = sdrOutputMode == mode,
                                    onClick = {
                                        sdrOutputMode = mode
                                        preferences.sdrOutputMode = mode
                                    },
                                )
                            }
                        }
                    }
                    item {
                        SettingsStickerSection(
                            tag = "HDR",
                            title = "HDR / 杜比视界色彩管线（仅 HDR 片源生效）",
                            accent = c.accentSecondary,
                        ) {
                            HdrOutputMode.entries.forEach { mode ->
                                SelectableStickerRow(
                                    title = mode.label,
                                    subtitle = mode.description,
                                    selected = hdrOutputMode == mode,
                                    onClick = {
                                        hdrOutputMode = mode
                                        preferences.hdrOutputMode = mode
                                    },
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "HDR 动态对比度恢复 (Contrast Recovery)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.inkSecondary,
                                )
                                Text(
                                    "%.2f".format(Locale.ROOT, hdrContrastRecovery),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Black,
                                    color = c.accentSecondary,
                                )
                            }
                            Slider(
                                value = hdrContrastRecovery,
                                onValueChange = { raw ->
                                    val snapped = (raw * 20f).roundToInt() / 20f
                                    hdrContrastRecovery = snapped
                                    preferences.hdrContrastRecovery = snapped
                                },
                                valueRange = 0f..1.0f,
                                colors = SliderDefaults.colors(
                                    thumbColor = c.accentSecondary,
                                    activeTrackColor = c.accentSecondary,
                                ),
                            )
                            Text(
                                "HDR / 杜比视界 色调映射曲线",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.inkSecondary,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ToneMappingMode.entries.chunked(3).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        row.forEach { mode ->
                                            StickerChoiceChip(
                                                modifier = Modifier.weight(1f),
                                                label = mode.label,
                                                selected = toneMapping == mode,
                                                onClick = {
                                                    toneMapping = mode
                                                    preferences.toneMapping = mode
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            OptionDescriptionBox(
                                title = toneMapping.label,
                                description = toneMapping.description,
                                accent = c.accentSecondary,
                            )
                        }
                    }
                }

                SettingsCategory.PLAYBACK_AUDIO -> {
                    item {
                        SettingsStickerSection(
                            tag = "REFRESH",
                            title = "高刷整数倍去抖（不插帧）",
                            accent = c.accentSecondary,
                        ) {
                            FrameRateTarget.entries.forEach { t ->
                                SelectableStickerRow(
                                    title = t.label,
                                    subtitle = t.description,
                                    selected = frameRateTarget == t,
                                    onClick = {
                                        frameRateTarget = t
                                        preferences.frameRateTarget = t
                                    },
                                )
                            }
                        }
                    }
                    item {
                        SettingsStickerSection(
                            tag = "ENGINE",
                            title = "解码、音效与性能监控",
                            accent = c.accentPrimary,
                        ) {
                            SwitchRow(
                                title = "硬件解码优先 (MediaCodec)",
                                subtitle = "低功耗 4K HDR 零拷贝解码，异常时自动回退拷回内存",
                                checked = hwdec,
                                onCheckedChange = {
                                    hwdec = it
                                    preferences.useHardwareDecoding = it
                                },
                            )
                            SwitchRow(
                                title = "夜间人声动态响度增强",
                                subtitle = "dynaudnorm 按帧自适应归一化，抬高对白不拉爆底噪",
                                checked = nightAudio,
                                onCheckedChange = {
                                    nightAudio = it
                                    preferences.nightAudioBoost = it
                                },
                            )
                            SwitchRow(
                                title = "默认显示极简性能小胶囊",
                                subtitle = "顶角紧凑展示位深、零拷贝、帧率、掉帧与生效管线",
                                checked = showMiniPerf,
                                onCheckedChange = {
                                    showMiniPerf = it
                                    preferences.showMiniPerfOverlay = it
                                },
                            )
                            SwitchRow(
                                title = "默认显示 MPV 详细统计",
                                subtitle = "展示 libmpv 原生全屏技参面板",
                                checked = showStats,
                                onCheckedChange = {
                                    showStats = it
                                    preferences.showStatsByDefault = it
                                },
                            )
                        }
                    }
                }

                SettingsCategory.CLOUD_SCRAPER -> {
                    item {
                        SettingsStickerSection(
                            tag = "PROXY",
                            title = "网盘满血并发代理",
                            accent = c.accentCyan,
                        ) {
                            Text(
                                "并发分片线程（推荐 6~8 线程；AIMD 防风控遇 503 自动降并发冷静，不进限速小黑屋）",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.inkSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(1 to "直连", 4 to "4 线程", 6 to "6 线程", 8 to "8 线程", 12 to "12 线程").forEach { (n, lbl) ->
                                    StickerChoiceChip(
                                        modifier = Modifier.weight(1f),
                                        label = lbl,
                                        selected = proxyConcurrency == n,
                                        onClick = {
                                            proxyConcurrency = n
                                            preferences.proxyConcurrency = n
                                        },
                                    )
                                }
                            }
                            OptionDescriptionBox(
                                title = if (proxyConcurrency <= 1) "直连模式" else "${proxyConcurrency} 线程 · AIMD 防风控加速",
                                description = if (proxyConcurrency <= 1) {
                                    "跳过本地代理直接播放原画直链，适合已满速的本地/WebDAV 源。"
                                } else {
                                    "HTTP/1.1 2MiB 大分片 + 零空转环形缓冲；迅雷原盘 4 路起步平滑爬升最高 8 路，夸克稳在 6~8 路零断连。"
                                },
                                accent = c.accentCyan,
                            )

                            Text(
                                "迅雷播放线路（原盘无损 vs 官方 10 MB/s 专网）",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.inkSecondary,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThunderStreamMode.entries.forEach { mode ->
                                    StickerChoiceChip(
                                        modifier = Modifier.weight(1f),
                                        label = mode.shortLabel,
                                        selected = thunderStreamMode == mode,
                                        onClick = {
                                            thunderStreamMode = mode
                                            preferences.thunderStreamMode = mode
                                            onThunderStreamModeChanged()
                                        },
                                    )
                                }
                            }
                            OptionDescriptionBox(
                                title = thunderStreamMode.label,
                                description = thunderStreamMode.description,
                                accent = c.accentPrimary,
                            )
                        }
                    }
                    item {
                        SettingsStickerSection(
                            tag = "SUB",
                            title = "字幕与海报刮削",
                            accent = c.accentPrimary,
                        ) {
                            SwitchRow(
                                title = "自动挂载网盘同目录外挂字幕",
                                subtitle = "起播后自动匹配简日双语 ASS/SRT",
                                checked = autoCloudSub,
                                onCheckedChange = {
                                    autoCloudSub = it
                                    preferences.autoMatchCloudSubtitles = it
                                },
                            )
                            OutlinedTextField(
                                value = tmdbCred,
                                onValueChange = {
                                    tmdbCred = it
                                    preferences.tmdbCredential = it
                                },
                                label = { Text("TMDB API Key / Read Access Token（选填）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = subLang,
                                onValueChange = {
                                    subLang = it
                                    preferences.preferredSubLang = it
                                },
                                label = { Text("首选字幕语言优先级") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = fontDir,
                                onValueChange = {
                                    fontDir = it
                                    preferences.customFontsDir = it
                                },
                                label = { Text("ASS 自定义字体目录（选填）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    item {
                        SettingsStickerSection(
                            tag = "WEBDAV",
                            title = "WebDAV / Alist 连接",
                            accent = c.accentSecondary,
                        ) {
                            OutlinedTextField(
                                value = davUrl,
                                onValueChange = { davUrl = it },
                                label = { Text("WebDAV / Alist 服务器地址") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = davUser,
                                    onValueChange = { davUser = it },
                                    label = { Text("用户名") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = davPass,
                                    onValueChange = { davPass = it },
                                    label = { Text("密码") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Button(
                                    onClick = {
                                        preferences.webDavConfig = WebDavConfig(davUrl, davUser, davPass)
                                        davSavedTip = "已保存 WebDAV 配置 ✓"
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = c.accentPrimary,
                                        contentColor = c.onAccentPrimary,
                                    ),
                                ) {
                                    Text("保存 WebDAV", fontWeight = FontWeight.Black)
                                }
                                if (davSavedTip.isNotEmpty()) {
                                    Text(davSavedTip, style = MaterialTheme.typography.labelMedium, color = c.accentSecondary)
                                }
                            }
                        }
                    }
                }

                SettingsCategory.DATA_ABOUT -> {
                    item {
                        SettingsStickerSection(
                            tag = "RESET",
                            title = "清理本地缓存与记录",
                            accent = c.accentSecondary,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        preferences.clearWatchHistory()
                                        onHistoryCleared()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("清空观看历史", color = c.inkPrimary, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onLibraryCleared,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("清空海报墙索引", color = c.accentSecondary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    item {
                        SettingsStickerSection(
                            tag = "ABOUT",
                            title = "喵映 · Nekoview",
                            accent = c.accentPrimary,
                        ) {
                            Text(
                                text = "版本：v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.titleMedium,
                                color = c.inkPrimary,
                            )
                            Text(
                                text = "内核：libmpv gpu-next / Vulkan 1.3 / libplacebo / 24 款内置 GLSL 超分与色度着色器",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.inkSecondary,
                            )
                            Text(
                                text = "打包：arm64-v8a 16KB 页对齐 · V1+V2+V3 全方案永久固定签名",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.inkMuted,
                            )
                        }
                    }
                }
            }
        }
    }

    ZineCanvasBackground {
        if (isTablet) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Left category rail
                LazyColumn(
                    modifier = Modifier
                        .width(250.dp)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 6.dp),
                        ) {
                            StickerBadge(
                                label = "CONFIG",
                                bgColor = c.accentPrimary,
                                contentColor = c.onAccentPrimary,
                                tiltDegrees = -2f,
                            )
                            Text(
                                text = "控制台",
                                style = MaterialTheme.typography.headlineSmall.copy(fontStyle = FontStyle.Italic),
                                fontWeight = FontWeight.Black,
                                color = c.inkPrimary,
                            )
                        }
                    }
                    SettingsCategory.entries.forEach { cat ->
                        item(key = cat.name) {
                            CategoryNavCard(
                                category = cat,
                                summary = summaryFor(cat),
                                accent = accentFor(cat),
                                selected = tabletSelected == cat,
                                showChevron = false,
                                onClick = { tabletSelected = cat },
                            )
                        }
                    }
                }

                // Vertical divider hairline
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .fillMaxHeight()
                        .padding(vertical = 12.dp)
                        .background(c.stickerBorder.copy(alpha = 0.25f)),
                )

                // Right live detail pane
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    renderDetail(tabletSelected)
                }
            }
        } else {
            val active = mobileSelected
            if (active == null) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(bottom = 4.dp),
                        ) {
                            StickerBadge(
                                label = "CONFIG",
                                bgColor = c.accentPrimary,
                                contentColor = c.onAccentPrimary,
                                tiltDegrees = -2f,
                            )
                            Text(
                                text = "控制台 · 分类设置",
                                style = MaterialTheme.typography.displaySmall.copy(fontStyle = FontStyle.Italic),
                                color = c.inkPrimary,
                            )
                        }
                    }
                    SettingsCategory.entries.forEach { cat ->
                        item(key = cat.name) {
                            CategoryNavCard(
                                category = cat,
                                summary = summaryFor(cat),
                                accent = accentFor(cat),
                                selected = false,
                                showChevron = true,
                                onClick = { mobileSelected = cat },
                            )
                        }
                    }
                }
            } else {
                renderDetail(active)
            }
        }
    }
}

@Composable
private fun CategoryNavCard(
    category: SettingsCategory,
    summary: String,
    accent: Color,
    selected: Boolean,
    showChevron: Boolean,
    onClick: () -> Unit,
) {
    val c = ZineTheme.colors
    StickerCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        containerColor = if (selected) accent.copy(alpha = 0.18f) else c.cardElevated,
        borderColor = if (selected) accent else c.stickerBorder.copy(alpha = 0.45f),
        shadowColor = if (selected) accent else c.hardShadow.copy(alpha = 0.25f),
        shadowOffset = if (selected) 4.dp else 2.dp,
        cornerRadius = 14.dp,
        borderWidth = if (selected) 2.dp else 1.2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) accent else accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = category.icon,
                    contentDescription = category.title,
                    tint = if (selected) Color(0xFF0D0E12) else c.inkPrimary,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = category.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Black,
                    color = c.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showChevron) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = c.inkSecondary,
                )
            }
        }
    }
}

@Composable
private fun OptionDescriptionBox(
    title: String,
    description: String,
    accent: Color,
) {
    val c = ZineTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.10f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "当前：$title",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Black,
                color = c.inkPrimary,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = c.inkSecondary,
            )
        }
    }
}

@Composable
private fun SettingsStickerSection(
    tag: String,
    title: String,
    accent: Color,
    content: @Composable () -> Unit,
) {
    val c = ZineTheme.colors
    StickerCard(
        modifier = Modifier.fillMaxWidth(),
        shadowColor = accent,
        shadowOffset = 4.dp,
        cornerRadius = 16.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StickerBadge(label = tag, bgColor = accent, contentColor = Color(0xFF0D0E12), tiltDegrees = -2f)
                Text(title, style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
            }
            content()
        }
    }
}

@Composable
private fun StickerChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = ZineTheme.colors
    StickerCard(
        modifier = modifier,
        onClick = onClick,
        containerColor = if (selected) c.accentPrimary else c.cardElevated,
        borderColor = c.stickerBorder,
        shadowColor = if (selected) c.hardShadow else Color.Transparent,
        shadowOffset = if (selected) 3.dp else 0.dp,
        cornerRadius = 10.dp,
        borderWidth = if (selected) 2.dp else 1.2.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Black,
                color = if (selected) c.onAccentPrimary else c.inkPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SelectableStickerRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = ZineTheme.colors
    StickerCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        containerColor = if (selected) c.accentPrimary.copy(alpha = 0.16f) else c.cardElevated,
        borderColor = if (selected) c.accentPrimary else c.stickerBorder.copy(alpha = 0.45f),
        shadowOffset = if (selected) 3.dp else 0.dp,
        shadowColor = if (selected) c.accentPrimary else Color.Transparent,
        cornerRadius = 12.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = c.inkMuted)
            }
            if (selected) {
                StickerBadge(label = "ACTIVE", bgColor = c.accentPrimary, contentColor = c.onAccentPrimary)
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val c = ZineTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = c.inkMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccentPrimary,
                checkedTrackColor = c.accentPrimary,
            ),
        )
    }
}

@Composable
private fun ColorSwatchGrid(
    swatches: List<Int>,
    selectedArgb: Int,
    onSelect: (Int) -> Unit,
) {
    val c = ZineTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        swatches.chunked(6).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { argb ->
                    val isSel = argb == selectedArgb
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                width = if (isSel) 3.dp else 1.5.dp,
                                color = if (isSel) c.inkPrimary else c.stickerBorder.copy(alpha = 0.5f),
                                shape = CircleShape,
                            )
                            .clickable { onSelect(argb) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HueSliderRow(
    label: String,
    currentArgb: Int,
    onColorPicked: (Int) -> Unit,
) {
    val c = ZineTheme.colors
    val initialHue = remember(currentArgb) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(currentArgb, hsv)
        hsv[0]
    }
    var hue by remember(currentArgb) { mutableFloatStateOf(initialHue) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.inkSecondary)
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(currentArgb))
                .border(1.5.dp, c.stickerBorder, RoundedCornerShape(6.dp)),
        )
        Slider(
            value = hue,
            onValueChange = { nextHue ->
                hue = nextHue
                val rgb = android.graphics.Color.HSVToColor(floatArrayOf(nextHue, 0.85f, if (c.isDark) 0.98f else 0.86f))
                onColorPicked(rgb)
            },
            valueRange = 0f..360f,
            modifier = Modifier.weight(1f).height(28.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color(currentArgb),
                activeTrackColor = Color(currentArgb),
            ),
        )
    }
}
