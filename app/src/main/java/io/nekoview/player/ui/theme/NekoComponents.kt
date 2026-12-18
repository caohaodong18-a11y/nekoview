package io.nekoview.player.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Subtle Apple TV+ / Infuse inspired obsidian aurora canvas.
 * Keeps contrast crisp while elevating dark-mode depth well beyond flat #000000.
 */
@Composable
fun AuroraAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(NekoColors.Obsidian),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x2838BDF8), Color.Transparent),
                    center = Offset(w * 0.14f, h * 0.06f),
                    radius = maxOf(w, h) * 0.62f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x24A78BFA), Color.Transparent),
                    center = Offset(w * 0.88f, h * 0.18f),
                    radius = maxOf(w, h) * 0.54f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x14F472B6), Color.Transparent),
                    center = Offset(w * 0.62f, h * 0.92f),
                    radius = maxOf(w, h) * 0.5f,
                ),
            )
        }
        content()
    }
}

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    color: Color = Color(0xCC131624),
    borderAlpha: Float = 0.16f,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = color,
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = borderAlpha * 1.4f),
                    Color.White.copy(alpha = borderAlpha * 0.35f),
                    NekoColors.CyanAccent.copy(alpha = borderAlpha * 0.5f),
                ),
            ),
        ),
        content = content,
    )
}

@Composable
fun NekoPillBadge(
    label: String,
    accent: Color = NekoColors.CyanAccent,
    filled: Boolean = false,
) {
    Surface(
        shape = CircleShape,
        color = if (filled) accent.copy(alpha = 0.88f) else accent.copy(alpha = 0.15f),
        border = if (filled) null else BorderStroke(0.8.dp, accent.copy(alpha = 0.38f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (filled) Color(0xFF06161B) else accent,
            fontWeight = if (filled) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

/**
 * Vector prism cat-ear emblem matching the app launcher icon for tablet NavigationRail branding.
 */
@Composable
fun NekoviewBrandMark(size: Dp = 36.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val outer = Path().apply {
            moveTo(w * 0.16f, h * 0.34f)
            lineTo(w * 0.28f, h * 0.12f)
            lineTo(w * 0.41f, h * 0.36f)
            lineTo(w * 0.59f, h * 0.36f)
            lineTo(w * 0.72f, h * 0.12f)
            lineTo(w * 0.84f, h * 0.34f)
            lineTo(w * 0.90f, h * 0.82f)
            lineTo(w * 0.82f, h * 0.90f)
            lineTo(w * 0.18f, h * 0.90f)
            lineTo(w * 0.10f, h * 0.82f)
            close()
        }
        drawPath(
            path = outer,
            brush = Brush.linearGradient(
                listOf(NekoColors.CyanAccent, NekoColors.VioletAccent, NekoColors.RoseAccent),
            ),
        )
        val play = Path().apply {
            moveTo(w * 0.42f, h * 0.48f)
            lineTo(w * 0.68f, h * 0.63f)
            lineTo(w * 0.42f, h * 0.78f)
            close()
        }
        drawPath(path = play, color = Color(0xFF0A0C14))
    }
}
