package io.nekoview.player.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.nekoview.player.core.store.AccentPalettePreset
import io.nekoview.player.core.store.ThemeMode

/**
 * Legacy static palette retained for compatibility with dark-only overlays (e.g. player HUD).
 */
object NekoColors {
    val Obsidian = Color(0xFF0E0F13)
    val SurfaceCard = Color(0xFF171922)
    val SurfaceElevated = Color(0xFF202330)
    val GlassStroke = Color(0x33FFFFFF)
    val GlassFill = Color(0xCC12141D)
    val CyanAccent = Color(0xFF00F0FF)
    val VioletAccent = Color(0xFFA78BFA)
    val RoseAccent = Color(0xFFFF2E88)
    val AcidYellow = Color(0xFFE8FF3B)
    val EmeraldBadge = Color(0xFF34D399)
    val AmberWarn = Color(0xFFFBBF24)
    val TextPrimary = Color(0xFFF7F7FA)
    val TextSecondary = Color(0xFFA9B0C4)
    val TextMuted = Color(0xFF6E758C)
}

@Immutable
data class NekoZineColors(
    val isDark: Boolean,
    val paperBg: Color,
    val dotGrid: Color,
    val cardBg: Color,
    val cardElevated: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val stickerBorder: Color,
    val hardShadow: Color,
    val accentPrimary: Color,
    val onAccentPrimary: Color,
    val accentSecondary: Color,
    val onAccentSecondary: Color,
    val accentCyan: Color,
    val tapeTint: Color,
    val navBg: Color,
)

private fun bestOnColor(bg: Color): Color =
    if (bg.luminance() > 0.42f) Color(0xFF0D0E12) else Color(0xFFFFFFFF)

fun buildZineColors(
    isDark: Boolean,
    preset: AccentPalettePreset,
    customPrimaryArgb: Int = preset.darkPrimaryArgb,
    customSecondaryArgb: Int = preset.darkSecondaryArgb,
): NekoZineColors {
    val primary = when {
        preset == AccentPalettePreset.CUSTOM -> Color(customPrimaryArgb)
        isDark -> Color(preset.darkPrimaryArgb)
        else -> Color(preset.lightPrimaryArgb)
    }
    val secondary = when {
        preset == AccentPalettePreset.CUSTOM -> Color(customSecondaryArgb)
        isDark -> Color(preset.darkSecondaryArgb)
        else -> Color(preset.lightSecondaryArgb)
    }
    return if (isDark) {
        NekoZineColors(
            isDark = true,
            paperBg = Color(0xFF0D0E12),
            dotGrid = Color(0x18FFFFFF),
            cardBg = Color(0xFF161821),
            cardElevated = Color(0xFF1F2230),
            inkPrimary = Color(0xFFF7F7FA),
            inkSecondary = Color(0xFFB4BACE),
            inkMuted = Color(0xFF777E96),
            stickerBorder = Color(0xFFEAEAF2),
            hardShadow = Color(0xFF000000),
            accentPrimary = primary,
            onAccentPrimary = bestOnColor(primary),
            accentSecondary = secondary,
            onAccentSecondary = bestOnColor(secondary),
            accentCyan = Color(0xFF00F0FF),
            tapeTint = primary.copy(alpha = 0.72f),
            navBg = Color(0xFF12141C),
        )
    } else {
        NekoZineColors(
            isDark = false,
            paperBg = Color(0xFFF3EFE6), // Warm Japanese zine paper
            dotGrid = Color(0x1A141418),
            cardBg = Color(0xFFFFFFFF),
            cardElevated = Color(0xFFFAF7F0),
            inkPrimary = Color(0xFF141418),
            inkSecondary = Color(0xFF474A57),
            inkMuted = Color(0xFF7B7F8F),
            stickerBorder = Color(0xFF141418),
            hardShadow = Color(0xFF141418),
            accentPrimary = primary,
            onAccentPrimary = bestOnColor(primary),
            accentSecondary = secondary,
            onAccentSecondary = bestOnColor(secondary),
            accentCyan = Color(0xFF0088CC),
            tapeTint = Color(0xFFE8FF3B).copy(alpha = 0.82f),
            navBg = Color(0xFFECE6D8),
        )
    }
}

val LocalNekoZineColors = staticCompositionLocalOf {
    buildZineColors(isDark = true, preset = AccentPalettePreset.ZINE_ACID)
}

object ZineTheme {
    val colors: NekoZineColors
        @Composable get() = LocalNekoZineColors.current
}

private fun buildTypography(c: NekoZineColors): Typography = Typography(
    displaySmall = TextStyle(
        fontSize = 30.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.Black,
        letterSpacing = (-0.8).sp,
        color = c.inkPrimary,
    ),
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.4).sp,
        color = c.inkPrimary,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Bold,
        color = c.inkPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        color = c.inkSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.3.sp,
        color = c.inkSecondary,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.2.sp,
        color = c.inkMuted,
    ),
)

@Composable
fun NekoviewTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accentPreset: AccentPalettePreset = AccentPalettePreset.ZINE_ACID,
    customPrimaryArgb: Int = accentPreset.darkPrimaryArgb,
    customSecondaryArgb: Int = accentPreset.darkSecondaryArgb,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.AUTO -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val zine = buildZineColors(
        isDark = isDark,
        preset = accentPreset,
        customPrimaryArgb = customPrimaryArgb,
        customSecondaryArgb = customSecondaryArgb,
    )
    val scheme = if (isDark) {
        darkColorScheme(
            primary = zine.accentPrimary,
            onPrimary = zine.onAccentPrimary,
            secondary = zine.accentSecondary,
            onSecondary = zine.onAccentSecondary,
            tertiary = zine.accentCyan,
            background = zine.paperBg,
            onBackground = zine.inkPrimary,
            surface = zine.cardBg,
            onSurface = zine.inkPrimary,
            surfaceVariant = zine.cardElevated,
            onSurfaceVariant = zine.inkSecondary,
            outline = zine.stickerBorder,
        )
    } else {
        lightColorScheme(
            primary = zine.accentPrimary,
            onPrimary = zine.onAccentPrimary,
            secondary = zine.accentSecondary,
            onSecondary = zine.onAccentSecondary,
            tertiary = zine.accentCyan,
            background = zine.paperBg,
            onBackground = zine.inkPrimary,
            surface = zine.cardBg,
            onSurface = zine.inkPrimary,
            surfaceVariant = zine.cardElevated,
            onSurfaceVariant = zine.inkSecondary,
            outline = zine.stickerBorder,
        )
    }

    CompositionLocalProvider(LocalNekoZineColors provides zine) {
        MaterialTheme(
            colorScheme = scheme,
            typography = buildTypography(zine),
            content = content,
        )
    }
}
