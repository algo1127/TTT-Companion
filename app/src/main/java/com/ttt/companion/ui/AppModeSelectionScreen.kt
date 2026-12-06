package com.ttt.companion.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

private val T = CompanionTheme

@Composable
fun AppModeSelectionScreen(
    onModeSelected: (MainViewModel.AppMode) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenUser: () -> Unit = {}
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val reveal by animateFloatAsState(
        if (entered) 1f else 0f,
        tween(700, 80, FastOutSlowInEasing),
        label = "hero-reveal"
    )
    // The headline's gradient breathes between neighbouring hues, like the Setup hero.
    val hue by rememberInfiniteTransition(label = "mode-hue").animateFloat(
        0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "hue"
    )
    val m = 0.5f + 0.5f * sin((2.0 * PI * hue).toFloat())
    val heroBrush = Brush.linearGradient(
        listOf(lerp(T.Blue, T.Lavender, m), lerp(T.Lavender, T.Pink, m), lerp(T.Pink, T.Blue, m))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(T.Surface, T.Ink)))
            .energyField(CompanionEnergy.Idle, intensity = 0.12f, driftMs = 9000)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(12.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(
                icon = Icons.Default.Person,
                contentDescription = "User profile",
                tint = T.TextPrimary,
                onClick = onOpenUser
            )
            Spacer(Modifier.width(8.dp))
            GlassIconButton(
                icon = Icons.Default.Settings,
                contentDescription = "Settings",
                tint = T.TextPrimary,
                onClick = onOpenSettings
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(24.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = reveal
                    translationY = (1f - reveal) * 20.dp.toPx()
                }
            ) {
                Text(
                    "Choose your experience",
                    style = androidx.compose.ui.text.TextStyle(
                        brush = heroBrush,
                        fontFamily = T.DisplayFont,
                        fontSize = 30.sp,
                        lineHeight = 36.sp,
                        letterSpacing = (-0.6).sp,
                        fontWeight = FontWeight.Normal
                    ),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Two ways to meet your companion. Switch anytime.",
                    color = T.TextSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ModeCard(
                    title = "2D chat",
                    description = "Text-first conversation. Light, fast, easy on battery.",
                    icon = Icons.Default.ChatBubbleOutline,
                    accent = T.Blue,
                    energy = CompanionEnergy.Idle,
                    enterDelay = 180,
                    modifier = Modifier.weight(1f),
                    onClick = { onModeSelected(MainViewModel.AppMode.MODE_2D) }
                )
                ModeCard(
                    title = "3D avatar",
                    description = "Full presence in your space. Richer, heavier.",
                    icon = Icons.Default.ViewInAr,
                    accent = T.Pink,
                    energy = CompanionEnergy.Speaking,
                    enterDelay = 280,
                    modifier = Modifier.weight(1f),
                    onClick = { onModeSelected(MainViewModel.AppMode.MODE_3D) }
                )
            }

            Text(
                "You can change this later from the menu.",
                modifier = Modifier.graphicsLayer { alpha = reveal },
                color = T.TextSecondary.copy(alpha = 0.65f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ModeCard(
    title: String,
    description: String,
    icon: ImageVector,
    accent: Color,
    energy: List<Color>,
    enterDelay: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val pressed by interaction.collectIsPressedAsState()

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val reveal by animateFloatAsState(
        if (entered) 1f else 0f,
        tween(600, enterDelay, FastOutSlowInEasing),
        label = "card-reveal"
    )
    val scale by animateFloatAsState(
        if (pressed) 0.97f else 1f,
        spring(dampingRatio = 0.6f, stiffness = 700f),
        label = "card-scale"
    )
    val pressGlow by animateFloatAsState(if (pressed) 1f else 0f, tween(250), label = "card-press")
    val shape = RoundedCornerShape(26.dp)

    Box(
        modifier = modifier
            .height(220.dp)
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                alpha = reveal
                translationY = (1f - reveal) * 24.dp.toPx()
            }
            .clip(shape)
            .background(T.Surface.copy(alpha = 0.9f))
            .border(1.dp, lerp(T.Hairline, accent.copy(alpha = 0.35f), pressGlow), shape)
            .energyField(colors = energy, intensity = pressGlow * 0.9f, scrimAlpha = 0f, driftMs = 4200)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = accent),
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(14.dp))
            Text(
                title,
                color = T.TextPrimary,
                fontFamily = T.DisplayFont,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(8.dp))
            Text(
                description,
                color = T.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}