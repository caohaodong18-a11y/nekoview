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
import androidx.compose.ui.unit.dp
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.ui.theme.NekoColors

@Composable
fun SettingsScreen(
    isTablet: Boolean,
    preferences: AppPreferences,
    onHistoryCleared: () -> Unit,
    onPresetChanged: (Anime4KPreset) -> Unit,
) {
    var selectedPreset by remember { mutableStateOf(preferences.defaultAnime4K) }
    var autoAnime4K by remember { mutableStateOf(preferences.autoAnime4KForAnime) }
    var useGpuNext by remember { mutableStateOf(preferences.useGpuNext) }
    var useHwDec by remember { mutableStateOf(preferences.useHardwareDecoding) }
    var showStats by remember { mutableStateOf(preferences.showStatsByDefault) }
    var subLang by remember { mutableStateOf(preferences.preferredSubLang) }
    var fontDir by remember { mutableStateOf(preferences.customFontsDir) }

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
            SettingsCard(title = "Anime4K 实时超分默认预设") {
                Anime4KPreset.entries.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selectedPreset = preset
                                preferences.defaultAnime4K = preset
                                onPresetChanged(preset)
                            }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedPreset == preset,
                            onClick = {
                                selectedPreset = preset
                                preferences.defaultAnime4K = preset
                                onPresetChanged(preset)
                            },
                            colors = RadioButtonDefaults.colors(selectedColor = NekoColors.CyanAccent),
                        )
                        Column(modifier = Modifier.padding(start = 6.dp)) {
                            Text(preset.label, style = MaterialTheme.typography.titleMedium)
                            Text(preset.description, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        item {
            SettingsCard(title = "渲染与解码") {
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
                    subtitle = "基于 libplacebo + Vulkan，HDR 色调映射与超分质感更佳",
                    checked = useGpuNext,
                    onCheckedChange = {
                        useGpuNext = it
                        preferences.useGpuNext = it
                    },
                )
                SettingToggleRow(
                    title = "硬件解码优先 (hwdec=auto)",
                    subtitle = "省电低发热；奇葩老片源可关闭切换纯软解",
                    checked = useHwDec,
                    onCheckedChange = {
                        useHwDec = it
                        preferences.useHardwareDecoding = it
                    },
                )
                SettingToggleRow(
                    title = "默认显示帧率与解码统计 HUD",
                    subtitle = "排查卡顿 / 掉帧 / Anime4K 耗时用",
                    checked = showStats,
                    onCheckedChange = {
                        showStats = it
                        preferences.showStatsByDefault = it
                    },
                )
            }
        }

        item {
            SettingsCard(title = "字幕与字体（满血 ASS）") {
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
                    }) {
                        Text("清空", color = NekoColors.RoseAccent)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NekoColors.SurfaceCard,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
