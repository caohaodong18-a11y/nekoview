package io.nekoview.player.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Zine / Scrapbook printed paper canvas: halftone dot grid + subtle corner accent ink wash.
 */
@Composable
fun ZineCanvasBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = ZineTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.paperBg),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Soft printed ink wash in opposite corners
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(c.accentPrimary.copy(alpha = if (c.isDark) 0.08f else 0.10f), Color.Transparent),
                    center = Offset(w * 0.08f, h * 0.05f),
                    radius = maxOf(w, h) * 0.45f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(c.accentSecondary.copy(alpha = if (c.isDark) 0.09f else 0.08f), Color.Transparent),
                    center = Offset(w * 0.92f, h * 0.88f),
                    radius = maxOf(w, h) * 0.45f,
                ),
            )
            // Halftone print dot matrix
            val step = 22.dp.toPx()
            val dotRadius = 1.15.dp.toPx()
            var y = step / 2f
            while (y < h) {
                var x = step / 2f
                while (x < w) {
                    drawCircle(color = c.dotGrid, radius = dotRadius, center = Offset(x, y))
                    x += step
                }
                y += step
            }
        }
        content()
    }
}

/**
 * Legacy alias mapped directly to the new ZineCanvasBackground.
 */
@Composable
fun AuroraAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) = ZineCanvasBackground(modifier = modifier, content = content)

/**
 * Die-cut Neo-Brutalist Sticker Card with hard offset shadow, crisp border, optional tilt,
 * optional washi tape strip, and physical spring press + haptic feedback.
 */
@Composable
fun StickerCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = ZineTheme.colors.cardBg,
    borderColor: Color = ZineTheme.colors.stickerBorder,
    shadowColor: Color = ZineTheme.colors.hardShadow,
    cornerRadius: Dp = 14.dp,
    borderWidth: Dp = 2.dp,
    shadowOffset: Dp = 4.dp,
    tiltDegrees: Float = 0f,
    showTape: Boolean = false,
    tapeColor: Color = ZineTheme.colors.tapeTint,
    content: @Composable BoxScope.() -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressShift by animateDpAsState(
        targetValue = if (isPressed && onClick != null) shadowOffset * 0.72f else 0.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "stickerPressShift",
    )
    val scale by animateFloatAsState(
        targetValue = if (isPressed && onClick != null) 0.985f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "stickerScale",
    )
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .graphicsLayer {
                rotationZ = tiltDegrees
                scaleX = scale
                scaleY = scale
            }
            .padding(end = shadowOffset, bottom = shadowOffset),
    ) {
        // Hard offset print shadow
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = shadowOffset, y = shadowOffset)
                .clip(shape)
                .background(shadowColor),
        )
        // Main sticker surface
        Box(
            modifier = Modifier
                .offset(x = pressShift, y = pressShift)
                .clip(shape)
                .background(containerColor)
                .border(borderWidth, borderColor, shape)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        }
                    } else Modifier,
                ),
            content = content,
        )
        // Optional translucent washi tape strip stuck across the top center
        if (showTape) {
            WashiTapeStrip(
                color = tapeColor,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-8).dp + pressShift)
                    .rotate(-2.5f),
            )
        }
    }
}

@Composable
fun WashiTapeStrip(
    color: Color = ZineTheme.colors.tapeTint,
    modifier: Modifier = Modifier,
) {
    val borderColor = ZineTheme.colors.stickerBorder.copy(alpha = 0.35f)
    Canvas(
        modifier = modifier
            .width(64.dp)
            .height(16.dp),
    ) {
        drawRect(color = color)
        // Diagonal subtle stripes
        val stripeStep = 8.dp.toPx()
        var x = -size.height
        while (x < size.width + size.height) {
            drawLine(
                color = Color.White.copy(alpha = 0.25f),
                start = Offset(x, size.height),
                end = Offset(x + size.height, 0f),
                strokeWidth = 2.dp.toPx(),
            )
            x += stripeStep
        }
        drawRect(color = borderColor, style = Stroke(width = 1.dp.toPx()))
    }
}

/**
 * Cinema Ticket Card with perforated side notches & barcode strip for Featured / Continue Watching.
 */
@Composable
fun TicketCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    accentColor: Color = ZineTheme.colors.accentPrimary,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = ZineTheme.colors
    StickerCard(
        modifier = modifier,
        onClick = onClick,
        containerColor = c.cardBg,
        borderColor = c.stickerBorder,
        shadowColor = accentColor,
        cornerRadius = 16.dp,
        borderWidth = 2.dp,
        shadowOffset = 5.dp,
        showTape = true,
        tapeColor = accentColor.copy(alpha = 0.85f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    // Perforated vertical ticket tear line on the right side
                    val tearX = size.width * 0.84f
                    drawLine(
                        color = c.stickerBorder.copy(alpha = 0.28f),
                        start = Offset(tearX, 12.dp.toPx()),
                        end = Offset(tearX, size.height - 12.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                    )
                    // Top & bottom circular punch notches
                    val notchR = 7.dp.toPx()
                    drawCircle(color = c.paperBg, radius = notchR, center = Offset(tearX, 0f))
                    drawCircle(color = c.paperBg, radius = notchR, center = Offset(tearX, size.height))
                },
            content = content,
        )
    }
}

/**
 * Die-cut sticker badge (or slanted rubber stamp when isStamp = true, e.g. "WATCHED ✓").
 */
@Composable
fun StickerBadge(
    label: String,
    modifier: Modifier = Modifier,
    bgColor: Color = ZineTheme.colors.accentPrimary,
    contentColor: Color = ZineTheme.colors.onAccentPrimary,
    borderColor: Color = ZineTheme.colors.stickerBorder,
    tiltDegrees: Float = 0f,
    isStamp: Boolean = false,
) {
    val shape = RoundedCornerShape(if (isStamp) 4.dp else 7.dp)
    Box(
        modifier = modifier
            .graphicsLayer { rotationZ = tiltDegrees }
            .then(
                if (isStamp) {
                    Modifier
                        .border(1.8.dp, bgColor, shape)
                        .background(bgColor.copy(alpha = 0.14f), shape)
                } else {
                    Modifier
                        .clip(shape)
                        .background(bgColor)
                        .border(1.4.dp, borderColor, shape)
                },
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isStamp) bgColor else contentColor,
            fontWeight = FontWeight.Black,
            letterSpacing = if (isStamp) 1.sp else 0.3.sp,
        )
    }
}

/**
 * Legacy bridge for GlassSurface -> crisp translucent dark sticker container (for player HUD & modals).
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    color: Color = Color(0xCC12141E),
    borderAlpha: Float = 0.25f,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = color,
        border = BorderStroke(
            width = 1.4.dp,
            color = Color.White.copy(alpha = borderAlpha.coerceIn(0.15f, 0.7f)),
        ),
        content = content,
    )
}

@Composable
fun NekoPillBadge(
    label: String,
    accent: Color = ZineTheme.colors.accentPrimary,
    filled: Boolean = false,
) {
    StickerBadge(
        label = label,
        bgColor = if (filled) accent else accent.copy(alpha = 0.18f),
        contentColor = if (filled) {
            if (accent == ZineTheme.colors.accentPrimary) ZineTheme.colors.onAccentPrimary else Color(0xFF0D0E12)
        } else accent,
        borderColor = if (filled) ZineTheme.colors.stickerBorder else accent.copy(alpha = 0.65f),
    )
}

/**
 * Editorial Zine Masthead with clickable interactive blinking cat mascot & instant Day/Night toggle.
 */
@Composable
fun ZineMasthead(
    issueLabel: String,
    title: String,
    subtitle: String,
    onToggleDayNight: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val c = ZineTheme.colors
    val haptic = LocalHapticFeedback.current
    var quipIndex by remember { mutableIntStateOf(-1) }
    val quips = remember {
        listOf(
            "今天看哪部番喵？",
            "Anime4K + 120Hz 已就绪！",
            "别戳耳朵啦，快点播放！",
            "爆米花备好了吗？",
            "喵映特刊 · 放映中 ✦",
        )
    }
    LaunchedEffect(quipIndex) {
        if (quipIndex >= 0) {
            delay(2200L)
            quipIndex = -1
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            Box {
                InteractiveNekoMascot(
                    size = 48.dp,
                    onPoke = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        quipIndex = (quipIndex + 1) % quips.size
                    },
                )
                this@Row.AnimatedVisibility(
                    visible = quipIndex >= 0,
                    enter = fadeIn() + scaleIn(initialScale = 0.8f),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f),
                    modifier = Modifier.offset(x = 54.dp, y = (-12).dp),
                ) {
                    if (quipIndex >= 0) {
                        StickerBadge(
                            label = quips[quipIndex],
                            bgColor = c.accentPrimary,
                            contentColor = c.onAccentPrimary,
                            tiltDegrees = -2f,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StickerBadge(
                        label = issueLabel,
                        bgColor = c.accentSecondary,
                        contentColor = c.onAccentSecondary,
                        tiltDegrees = -2f,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = c.inkMuted,
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Black,
                    ),
                    color = c.inkPrimary,
                )
            }
        }

        if (onToggleDayNight != null) {
            StickerCard(
                onClick = onToggleDayNight,
                containerColor = c.accentPrimary,
                borderColor = c.stickerBorder,
                shadowColor = c.hardShadow,
                cornerRadius = 12.dp,
                shadowOffset = 3.dp,
                tiltDegrees = 2f,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (c.isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = "切换日夜主题",
                        tint = c.onAccentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (c.isDark) "白昼" else "暗夜",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Black,
                        color = c.onAccentPrimary,
                    )
                }
            }
        }
    }
}

/**
 * Animated die-cut cyberpunk black cat silhouette that blinks periodically and bounces when poked!
 */
@Composable
fun InteractiveNekoMascot(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
    onPoke: (() -> Unit)? = null,
) {
    val c = ZineTheme.colors
    var poked by remember { mutableStateOf(false) }
    val pokeBounce by animateFloatAsState(
        targetValue = if (poked) -8f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMedium),
        label = "nekoPoke",
    )
    LaunchedEffect(poked) {
        if (poked) {
            delay(220L)
            poked = false
        }
    }

    val infinite = rememberInfiniteTransition(label = "nekoBlink")
    val blinkPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "blinkPhase",
    )
    val eyeOpen = !(blinkPhase in 0.92f..0.97f)

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = pokeBounce }
            .then(
                if (onPoke != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        poked = true
                        onPoke()
                    }
                } else Modifier,
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height

            val headPath = Path().apply {
                moveTo(w * 0.14f, h * 0.42f)
                lineTo(w * 0.22f, h * 0.10f)
                lineTo(w * 0.40f, h * 0.30f)
                lineTo(w * 0.60f, h * 0.30f)
                lineTo(w * 0.78f, h * 0.10f)
                lineTo(w * 0.86f, h * 0.42f)
                lineTo(w * 0.90f, h * 0.74f)
                lineTo(w * 0.74f, h * 0.90f)
                lineTo(w * 0.26f, h * 0.90f)
                lineTo(w * 0.10f, h * 0.74f)
                close()
            }
            // White die-cut sticker outline
            drawPath(
                path = headPath,
                color = c.stickerBorder,
                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
            )
            // Jet-black cat silhouette fill
            drawPath(path = headPath, color = Color(0xFF101116))

            // Glowing eyes (accent primary)
            val eyeColor = c.accentPrimary
            val eyeY = h * 0.56f
            if (eyeOpen) {
                drawRoundRect(
                    color = eyeColor,
                    topLeft = Offset(w * 0.27f, eyeY - h * 0.06f),
                    size = Size(w * 0.15f, h * 0.11f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRoundRect(
                    color = eyeColor,
                    topLeft = Offset(w * 0.58f, eyeY - h * 0.06f),
                    size = Size(w * 0.15f, h * 0.11f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            } else {
                drawLine(
                    color = eyeColor,
                    start = Offset(w * 0.27f, eyeY),
                    end = Offset(w * 0.42f, eyeY),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = eyeColor,
                    start = Offset(w * 0.58f, eyeY),
                    end = Offset(w * 0.73f, eyeY),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            // Tiny pink play-triangle nose
            val nose = Path().apply {
                moveTo(w * 0.46f, h * 0.67f)
                lineTo(w * 0.54f, h * 0.67f)
                lineTo(w * 0.50f, h * 0.73f)
                close()
            }
            drawPath(path = nose, color = c.accentSecondary)
        }
    }
}

/**
 * Brand mark for tablet NavigationRail — uses the animated die-cut cat mascot.
 */
@Composable
fun NekoviewBrandMark(size: Dp = 38.dp) {
    InteractiveNekoMascot(size = size)
}
