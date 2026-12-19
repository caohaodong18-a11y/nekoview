package io.nekoview.player.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.nekoview.player.core.cloud.WebDavConfig
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.store.AccentPalettePreset
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.ThemeMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
import io.nekoview.player.ui.theme.StickerBadge
import io.nekoview.player.ui.theme.StickerCard
import io.nekoview.player.ui.theme.ZineCanvasBackground
import io.nekoview.player.ui.theme.ZineTheme

@Composable
fun SettingsScreen(
    isTablet: Boolean,
    preferences: AppPreferences,
    onThemeChanged: () -> Unit,
    onHistoryCleared: () -> Unit,
    onLibraryCleared: () -> Unit,
    onPresetChanged: () -> Unit,
) {
    val c = ZineTheme.colors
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
    var autoCloudSub by remember { mutableStateOf(preferences.autoMatchCloudSubtitles) }
    var useGpuNext by remember { mutableStateOf(preferences.useGpuNext) }
    var hwdec by remember { mutableStateOf(preferences.useHardwareDecoding) }
    var videoQualityProfile by remember { mutableStateOf(preferences.videoQualityProfile) }
    var debandMode by remember { mutableStateOf(preferences.debandMode) }
    var hdrOutputMode by remember { mutableStateOf(preferences.hdrOutputMode) }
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

    ZineCanvasBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = if (isTablet) 30.dp else 18.dp,
                vertical = 22.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StickerBadge(
                        label = "CONFIG",
                        bgColor = c.accentPrimary,
                        contentColor = c.onAccentPrimary,
                        tiltDegrees = -2f,
                    )
                    Text(
                        text = "控制台 · 调色与引擎",
                        style = MaterialTheme.typography.displaySmall.copy(fontStyle = FontStyle.Italic),
                        color = c.inkPrimary,
                    )
                }
            }

            // 1. Theme & Custom Palette Studio (Day / Night + Free Color Tuning)
            item {
                SettingsStickerSection(
                    tag = "PALETTE",
                    title = "杂志主题 & 自由调色台",
                    accent = c.accentPrimary,
                ) {
                    Text("明暗模式（白天手账纸 / 暗夜放映房）", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = themeMode == mode
                            StickerChoiceChip(
                                modifier = Modifier.weight(1f),
                                label = mode.label,
                                selected = selected,
                                onClick = {
                                    themeMode = mode
                                    preferences.themeMode = mode
                                    onThemeChanged()
                                },
                            )
                        }
                    }

                    Text("撞色系预设（支持自定义）", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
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

                    if (accentPreset == AccentPalettePreset.CUSTOM) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

            // 2. Display Refresh Rate Matching (Judder-Free, Zero Interpolation)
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

            // 3. Super-Resolution & Chroma Shaders
            item {
                SettingsStickerSection(
                    tag = "SHADER",
                    title = "超分与色度着色器全家桶（24 款内置）",
                    accent = c.accentCyan,
                ) {
                    SwitchRow(
                        title = "动漫自动启用 ArtCNN C4F16 (FP16)",
                        subtitle = "识别为番剧且默认关闭时自动开启（4K 片源自动跳过）",
                        checked = autoAnime4K,
                        onCheckedChange = {
                            autoAnime4K = it
                            preferences.autoAnime4KForAnime = it
                        },
                    )
                    Text("色度上采样（4:2:0 色彩边缘重建，4K/1080p 皆受益）", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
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
                    Anime4KPreset.entries.forEach { preset ->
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

            // 4. Video, HDR, Proxy & Audio
            item {
                SettingsStickerSection(
                    tag = "STREAM",
                    title = "画质、网盘满血并发与音频",
                    accent = c.accentPrimary,
                ) {
                    Text("网盘并发分片线程（OkHttp 已解锁 32 并发池）", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(1 to "直连", 4 to "4 线程", 8 to "8 线程", 12 to "12 线程").forEach { (n, lbl) ->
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
                    SwitchRow(
                        title = "libmpv gpu-next (Vulkan / libplacebo)",
                        subtitle = "开启现代 Vulkan 渲染与广色域映射",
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
                    SwitchRow(
                        title = "硬件解码优先 (MediaCodec)",
                        subtitle = "低功耗 4K HDR 解码",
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
                        title = "自动挂载网盘同目录外挂字幕",
                        subtitle = "起播后自动匹配简日双语 ASS/SRT",
                        checked = autoCloudSub,
                        onCheckedChange = {
                            autoCloudSub = it
                            preferences.autoMatchCloudSubtitles = it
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
                    Text("HDR 输出模式", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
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
                    Text("HDR / 杜比视界 色调映射曲线", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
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
                }
            }

            // 5. Scraper, Subtitles & WebDAV
            item {
                SettingsStickerSection(
                    tag = "CLOUD",
                    title = "刮削、字幕字体与 WebDAV",
                    accent = c.accentSecondary,
                ) {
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

            // 6. Data Reset
            item {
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
