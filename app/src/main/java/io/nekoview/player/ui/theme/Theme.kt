package io.nekoview.player.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object NekoColors {
    val Obsidian = Color(0xFF090A0F)
    val SurfaceCard = Color(0xFF131622)
    val SurfaceElevated = Color(0xFF1A1E2E)
    val GlassStroke = Color(0x22FFFFFF)
    val GlassFill = Color(0xCC111420)
    val CyanAccent = Color(0xFF67E8F9)
    val VioletAccent = Color(0xFFA78BFA)
    val RoseAccent = Color(0xFFF472B6)
    val EmeraldBadge = Color(0xFF34D399)
    val AmberWarn = Color(0xFFFBBF24)
    val TextPrimary = Color(0xFFF5F7FF)
    val TextSecondary = Color(0xFFA0A8C0)
    val TextMuted = Color(0xFF6A728D)
}

private val NekoDarkScheme = darkColorScheme(
    primary = NekoColors.CyanAccent,
    onPrimary = Color(0xFF06161B),
    secondary = NekoColors.VioletAccent,
    onSecondary = Color(0xFF120C24),
    tertiary = NekoColors.RoseAccent,
    background = NekoColors.Obsidian,
    onBackground = NekoColors.TextPrimary,
    surface = NekoColors.SurfaceCard,
    onSurface = NekoColors.TextPrimary,
    surfaceVariant = NekoColors.SurfaceElevated,
    onSurfaceVariant = NekoColors.TextSecondary,
    outline = NekoColors.GlassStroke,
)

private val NekoTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
        color = NekoColors.TextPrimary,
    ),
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
        color = NekoColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        color = NekoColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        color = NekoColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
        color = NekoColors.TextSecondary,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        color = NekoColors.TextMuted,
    ),
)

@Composable
fun NekoviewTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NekoDarkScheme,
        typography = NekoTypography,
        content = content,
    )
}
