package io.nekoview.player.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.nekoview.player.core.cloud.WebDavConfig
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.engine.InterpolationFilter
import io.nekoview.player.core.engine.PlayerKernel
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.ui.theme.NekoColors

@Composable
fun SettingsScreen(
    isTablet: Boolean,
    preferences: AppPreferences,
    onHistoryCleared: () -> Unit,
    onLibraryCleared: () -> Unit,
    onPresetChanged: (Anime4KPreset) -> Unit,
) {
    var selectedPreset by remember { mutableStateOf(preferences.defaultAnime4K) }
    var krigEnabled by remember { mutableStateOf(preferences.enableKrigBilateral) }
    var customShaderPath by remember { mutableStateOf(preferences.customShaderPath) }
    var selectedToneMapping by remember { mutableStateOf(preferences.toneMapping) }
    var autoAnime4K by remember { mutableStateOf(preferences.autoAnime4KForAnime) }
    var autoMatchSub by remember { mutableStateOf(preferences.autoMatchCloudSubtitles) }
    var useGpuNext by remember { mutableStateOf(preferences.useGpuNext) }
    var useHwDec by remember { mutableStateOf(preferences.useHardwareDecoding) }
    var nightAudio by remember { mutableStateOf(preferences.nightAudioBoost) }
    var proxyConcurrency by remember { mutableStateOf(preferences.proxyConcurrency) }
    var frameRateTarget by remember { mutableStateOf(preferences.frameRateTarget) }
    var interpFilter by remember { mutableStateOf(preferences.interpolationFilter) }
    var defaultKernel by remember { mutableStateOf(preferences.defaultKernel) }
    var showStats by remember { mutableStateOf(preferences.showStatsByDefault) }
    var subLang by remember { mutableStateOf(preferences.preferredSubLang) }
    var fontDir by remember { mutableStateOf(preferences.customFontsDir) }
    var tmdbCred by remember { mutableStateOf(preferences.tmdbCredential) }

    val initialDav = remember { preferences.webDavConfig }
    var davUrl by remember { mutableStateOf(initialDav.serverUrl) }
    var davUser by remember { mutableStateOf(initialDav.username) }
    var davPass by remember { mutableStateOf(initialDav.password) }
    var davSavedTip by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(NekoColors.Obsidian),
        contentPadding = PaddingValues(
            horizontal = if (isTablet) 32.dp else 18.dp,
            vertical = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Text("设置", style = MaterialTheme.typography.displaySmall)
        }

        item {
            SettingsCard(title = "超分辨率全家桶（Anime4K / FSRCNNX / FSR / CAS）") {
                SettingToggleRow(
                    title = "叠加 KrigBilateral 色度上采样",
                    subtitle = "可与任意超分方案组合，改善 4:2:0 红边锯齿与色溢",
                    checked = krigEnabled,
                    onCheckedChange = {
                        krigEnabled = it
                        preferences.enableKrigBilateral = it
                    },
                )
                Anime4KPreset.entries.forEach { preset ->
                    RadioRow(
                        title = preset.label,
                        subtitle = preset.description,
                        selected = selectedPreset == preset,
                        onSelect = {
                            selectedPreset = preset
                            preferences.defaultAnime4K = preset
                            onPresetChanged(preset)
                        },
                    )
                }
                OutlinedTextField(
                    value = customShaderPath,
                    onValueChange = {
                        customShaderPath = it
                        preferences.customShaderPath = it
                    },
                    label = { Text("额外自定义 GLSL 着色器路径（可选）") },
                    placeholder = { Text("例如 /storage/emulated/0/Shaders/ArtCNN.glsl") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            SettingsCard(title = "默认播放内核（双内核架构 · 播控栏可一键秒切）") {
                PlayerKernel.entries.forEach { kernel ->
                    RadioRow(
                        title = kernel.label,
                        subtitle = kernel.description,
                        selected = defaultKernel == kernel,
                        onSelect = {
                            defaultKernel = kernel
                            preferences.defaultKernel = kernel
                        },
                    )
                }
            }
        }

        item {
            SettingsCard(title = "分档插帧与高刷匹配（倍率 / 固定帧率）") {
                FrameRateTarget.entries.forEach { target ->
                    RadioRow(
                        title = target.label,
                        subtitle = target.description,
                        selected = frameRateTarget == target,
                        onSelect = {
                            frameRateTarget = target
                            preferences.frameRateTarget = target
                        },
                    )
                }
                Text("平滑滤波质感（tscale）", style = MaterialTheme.typography.labelMedium, color = NekoColors.VioletAccent)
                InterpolationFilter.entries.forEach { f ->
                    RadioRow(
                        title = f.label,
                        subtitle = f.description,
                        selected = interpFilter == f,
                        onSelect = {
                            interpFilter = f
                            preferences.interpolationFilter = f
                        },
                    )
                }
            }
        }

        item {
            SettingsCard(title = "HDR / 杜比视界色调映射（gpu-next）") {
                ToneMappingMode.entries.forEach { mode ->
                    RadioRow(
                        title = mode.label,
                        subtitle = mode.description,
                        selected = selectedToneMapping == mode,
                        onSelect = {
                            selectedToneMapping = mode
                            preferences.toneMapping = mode
                        },
                    )
                }
            }
        }

        item {
            SettingsCard(title = "网盘并发加速（突破单连接 80-100KB/s 限速）") {
                val options = listOf(
                    1 to "关闭（直连单线）" to "SVIP 账号单线已满速时可选",
                    4 to "4 线程并发" to "均衡省电，轻量提速",
                    8 to "8 线程并发（推荐）" to "内置本地 Range 代理 + 16MB 滑动缓冲",
                    12 to "12 线程并发" to "极限并发，适合大码率 4K 原盘",
                )
                options.forEach { (pair, sub) ->
                    val (count, title) = pair
                    RadioRow(
                        title = title,
                        subtitle = sub,
                        selected = proxyConcurrency == count,
                        onSelect = {
                            proxyConcurrency = count
                            preferences.proxyConcurrency = count
                        },
                    )
                }
            }
        }

        item {
            SettingsCard(title = "渲染、解码与音效") {
                SettingToggleRow(
                    title = "识别番剧时自动开启 Anime4K",
                    subtitle = "仅当默认档位为「关闭」时生效，自动切到 Lite (A)",
                    checked = autoAnime4K,
                    onCheckedChange = {
                        autoAnime4K = it
                        preferences.autoAnime4KForAnime = it
                    },
                )
                SettingToggleRow(
                    title = "启用 gpu-next 新一代渲染器",
                    subtitle = "基于 libplacebo + Vulkan + Display P3 广色域",
                    checked = useGpuNext,
                    onCheckedChange = {
                        useGpuNext = it
                        preferences.useGpuNext = it
                    },
                )
                SettingToggleRow(
                    title = "硬件解码优先 (hwdec=auto)",
                    subtitle = "省电低发热；奇葩片源可关闭切软解",
                    checked = useHwDec,
                    onCheckedChange = {
                        useHwDec = it
                        preferences.useHardwareDecoding = it
                    },
                )
                SettingToggleRow(
                    title = "夜间人声增强（动态范围压缩）",
                    subtitle = "压低爆炸声峰值、抬升轻声对白",
                    checked = nightAudio,
                    onCheckedChange = {
                        nightAudio = it
                        preferences.nightAudioBoost = it
                    },
                )
                SettingToggleRow(
                    title = "默认显示帧率与解码统计 HUD",
                    subtitle = "排查掉帧 / Anime4K 耗时用",
                    checked = showStats,
                    onCheckedChange = {
                        showStats = it
                        preferences.showStatsByDefault = it
                    },
                )
            }
        }

        item {
            SettingsCard(title = "双源海报墙刮削（Bangumi 免 Key + TMDB）") {
                Text(
                    "动漫默认直接走 Bangumi 公开 API，无需任何 Key；填写 TMDB v3 API Key 或 v4 Read Token 后可解锁电影与美剧中文海报墙。",
                    style = MaterialTheme.typography.labelSmall,
                    color = NekoColors.TextMuted,
                )
                OutlinedTextField(
                    value = tmdbCred,
                    onValueChange = {
                        tmdbCred = it
                        preferences.tmdbCredential = it
                    },
                    label = { Text("TMDB API Key / Bearer Token（可选）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            SettingsCard(title = "WebDAV / OpenList / Alist 连接") {
                OutlinedTextField(
                    value = davUrl,
                    onValueChange = { davUrl = it },
                    label = { Text("服务器地址") },
                    placeholder = { Text("http://192.168.1.10:5244/dav/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = davUser,
                    onValueChange = { davUser = it },
                    label = { Text("用户名（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = davPass,
                    onValueChange = { davPass = it },
                    label = { Text("密码（可选）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(davSavedTip, style = MaterialTheme.typography.labelSmall, color = NekoColors.EmeraldBadge)
                    Button(
                        onClick = {
                            preferences.webDavConfig = WebDavConfig(davUrl, davUser, davPass)
                            davSavedTip = "已保存 WebDAV 配置"
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NekoColors.CyanAccent,
                            contentColor = Color(0xFF06161B),
                        ),
                    ) { Text("保存", fontWeight = FontWeight.SemiBold) }
                }
            }
        }

        item {
            SettingsCard(title = "字幕与字体（满血 ASS）") {
                SettingToggleRow(
                    title = "网盘自动匹配同目录外挂字幕",
                    subtitle = "播放时自动拉取同名/同集 .ass / .srt（简日双语优先）",
                    checked = autoMatchSub,
                    onCheckedChange = {
                        autoMatchSub = it
                        preferences.autoMatchCloudSubtitles = it
                    },
                )
                OutlinedTextField(
                    value = subLang,
                    onValueChange = {
                        subLang = it
                        preferences.preferredSubLang = it
                    },
                    label = { Text("首选字幕语言代码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = fontDir,
                    onValueChange = {
                        fontDir = it
                        preferences.customFontsDir = it
                    },
                    label = { Text("自定义字体目录（可选）") },
                    placeholder = { Text("例如 /storage/emulated/0/Fonts") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            SettingsCard(title = "数据与隐私") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("清空本地播放记录", style = MaterialTheme.typography.titleMedium)
                        Text("不会退出网盘登录态", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = {
                        preferences.clearWatchHistory()
                        onHistoryCleared()
                    }) { Text("清空", color = NekoColors.RoseAccent) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("清空海报墙索引", style = MaterialTheme.typography.titleMedium)
                        Text("仅清除本地刮削缓存，不动网盘文件", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onLibraryCleared) {
                        Text("清空", color = NekoColors.RoseAccent)
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioRow(title: String, subtitle: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onSelect)
            .padding(vertical = 5.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            colors = RadioButtonDefaults.colors(selectedColor = NekoColors.CyanAccent),
        )
        Column(modifier = Modifier.padding(start = 6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NekoColors.SurfaceCard,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = NekoColors.CyanAccent)
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = NekoColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = NekoColors.Obsidian,
                checkedTrackColor = NekoColors.CyanAccent,
            ),
        )
    }
}
