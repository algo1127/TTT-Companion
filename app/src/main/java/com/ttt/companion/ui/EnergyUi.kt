package com.ttt.companion.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal object CompanionTheme {
    val Ink = Color(0xFF080A14)
    val Surface = Color(0xFF0F0F1B)
    val Navy = Color(0xFF1A1A2E)

    val Blue = Color(0xFF6699FF)
    val Cyan = Color(0xFF5CD6FF)
    val Lavender = Color(0xFFB28CFF)
    val Pink = Color(0xFFFF7FA8)
    val Coral = Color(0xFFFF6666)
    val Mint = Color(0xFF4DE3C8)

    val TextPrimary = Color(0xFFF3F4FA)
    val TextSecondary = Color(0xFFA3A8C0)
    val Hairline = Color.White.copy(alpha = 0.09f)

    val DisplayFont = FontFamily.SansSerif
}

/**
 * Hue-shifted pairs, not a rainbow. Each state gets two *neighbouring* hues so the
 * sweep's intersections bloom into a third colour (mint+cyan -> aqua, blue+lavender
 * -> periwinkle, pink+coral -> warm rose) instead of mud. No transparent stops:
 * dark gaps are what made the old ring look like a spinner toy.
 */
internal object CompanionEnergy {
    private val T = CompanionTheme
    val Idle         = listOf(T.Blue, T.Lavender)   // only used at low intensity during startup
    val Listening    = listOf(T.Mint, T.Cyan)
    val Transcribing = listOf(T.Lavender, T.Blue)
    val Thinking     = listOf(T.Blue, T.Cyan)
    val Speaking     = listOf(T.Pink, T.Coral)
}

/**
 * Ambient energy: a scrim + additive luminous blobs rising from the bottom edge,
 * plus a bright horizon line (your image 4). Drawn BEHIND the layout's content.
 * Additive blending is the literal "1+1=3": mint+cyan ignite into aqua where they meet.
 * At intensity ~0 only the scrim remains. No outlines anywhere.
 */
@Composable
internal fun Modifier.energyField(
    colors: List<Color>,
    intensity: Float,
    level: Float = 0f,
    driftMs: Int = 6000,
    scrimAlpha: Float = 0.88f   // NEW: 0 = glow only, for cards/pills with their own surface
): Modifier {
    val glow by animateFloatAsState(
        intensity.coerceIn(0f, 1f),
        tween(600, easing = FastOutSlowInEasing), label = "field-glow"
    )
    val amp by animateFloatAsState(level.coerceIn(0f, 1f), tween(120), label = "field-amp")
    val t = if (glow > 0.01f) {
        rememberInfiniteTransition(label = "field-drift").animateFloat(
            0f, 1f, infiniteRepeatable(tween(driftMs, easing = LinearEasing)), label = "drift"
        ).value
    } else 0f
    val currentColors by rememberUpdatedState(colors)

    return this.drawWithCache {
        val cs = currentColors
        val scrim = Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.45f to CompanionTheme.Ink.copy(alpha = 0.55f * (scrimAlpha / 0.88f)),
            1.0f to CompanionTheme.Ink.copy(alpha = scrimAlpha)
        )
        onDrawWithContent {
            if (scrimAlpha > 0f) drawRect(scrim)
            if (glow > 0.01f) {
                val w = size.width
                val h = size.height
                val strength = glow * (0.75f + 0.45f * amp)
                val baseR = w * 0.62f
                val baseY = h * 1.05f
                cs.forEachIndexed { i, c ->
                    val phase = i.toFloat() / cs.size
                    val a = (2.0 * PI * (t + phase)).toFloat()
                    // hue breathing: lean toward the neighbour, lift luminance at the peak
                    val mix = 0.5f + 0.5f * sin(a * 0.5f + phase * 3f)
                    val hue = lerp(c, cs[(i + 1) % cs.size], 0.35f * mix)
                    val lifted = lerp(hue, Color.White, 0.10f + 0.10f * mix)
                    val r = baseR * (0.85f + 0.25f * (0.5f + 0.5f * sin(a * 0.7f + i)))
                    val center = Offset(
                        w * (0.5f + 0.32f * cos(a)),
                        baseY - r * 0.10f - h * 0.06f * (0.5f + 0.5f * sin(a * 0.6f + phase * 5f))
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(lifted.copy(alpha = 0.5f * strength * (0.8f + 0.2f * mix)), Color.Transparent),
                            center = center, radius = r
                        ),
                        radius = r, center = center, blendMode = BlendMode.Plus
                    )
                }
                // horizon: the two hues slide into each other along the line
                val hm = 0.5f + 0.5f * sin((2.0 * PI * t).toFloat())
                val h0 = lerp(cs[0], cs[1], hm)
                val h1 = lerp(cs[1], cs[0], hm)
                val glowH = 48.dp.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.Transparent, h0.copy(alpha = 0.30f * glow)),
                        startY = h - glowH, endY = h
                    ),
                    topLeft = Offset(0f, h - glowH), size = Size(w, glowH),
                    blendMode = BlendMode.Plus
                )
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, h0.copy(alpha = 0.85f * glow),
                            h1.copy(alpha = 0.85f * glow), Color.Transparent)
                    ),
                    start = Offset(w * 0.06f, h - 1.dp.toPx()),
                    end = Offset(w * 0.94f, h - 1.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round,
                    blendMode = BlendMode.Plus
                )
            }
            drawContent()
        }
    }
}
