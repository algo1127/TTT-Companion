package com.ttt.companion.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

private val T = CompanionTheme

private val PROMPT_PHRASES = listOf(
    "Hello World, this is my voice reference.",
    "The quick brown fox jumps over the lazy dog.",
    "I am training my custom companion voice profile.",
    "Today is a wonderful day to talk together.",
    "Let's explore new ideas and have great conversations."
)

@Composable
fun VoiceEnrollmentScreen(
    viewModel: MainViewModel,
    onBackClick: () -> Unit
) {
    var showPrivacyDialog by remember { mutableStateOf(true) }
    var currentPromptIndex by remember { mutableStateOf(0) }
    var isRecording by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var isModelsReady by remember { mutableStateOf(false) }
    var modelLoadingText by remember { mutableStateOf("Checking voice recognition models...") }

    val recordedEmbeddings = remember { mutableStateListOf<FloatArray>() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(Unit) {
        scope.launch {
            modelLoadingText = "Downloading voice recognition models..."
            val ready = viewModel.ensureVoiceModelsReady()
            if (ready) {
                isModelsReady = true
            } else {
                errorMessage = "Failed to download voice recognition models. Check connection."
            }
        }
    }

    // Live mic level for the orb rings + waveform. If the enrollment recorder doesn't
    // publish RMS into audioAmplitude yet, wire it the same way as the TTS note —
    // until then the orb breathes on its idle floor instead of dancing.
    val micLevel by viewModel.audioAmplitude.collectAsStateWithLifecycle()
    val level = if (isRecording) micLevel.coerceIn(0f, 1f) else 0f

    val fieldColors = when {
        errorMessage != null -> listOf(T.Coral, T.Pink)
        isProcessing -> CompanionEnergy.Thinking
        isRecording -> CompanionEnergy.Listening
        else -> CompanionEnergy.Idle
    }
    val fieldIntensity = when {
        errorMessage != null -> 0.40f
        isProcessing -> 0.60f
        isRecording -> 0.35f + 0.5f * level
        else -> 0.12f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(T.Surface, T.Ink)))
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // Quiet header, same grammar as Chat2D.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = T.TextPrimary,
                    onClick = onBackClick
                )
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        "Voice training",
                        color = T.TextPrimary,
                        fontFamily = T.DisplayFont,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("On-device speaker recognition", color = T.TextSecondary, fontSize = 11.sp)
                }
                GlassIconButton(
                    icon = Icons.Default.Lock,
                    contentDescription = "Privacy details",
                    tint = T.TextSecondary,
                    onClick = { showPrivacyDialog = true }
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!isModelsReady) {
                    Spacer(Modifier.height(80.dp))
                    CircularProgressIndicator(color = T.Blue)
                    Spacer(Modifier.height(16.dp))
                    Text(modelLoadingText, color = T.TextPrimary, fontSize = 14.sp, textAlign = TextAlign.Center)
                    errorMessage?.let { err ->
                        Spacer(Modifier.height(12.dp))
                        Text(err, color = T.Coral, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    SampleProgress(
                        total = PROMPT_PHRASES.size,
                        captured = recordedEmbeddings.size,
                        current = currentPromptIndex
                    )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Sample ${(currentPromptIndex + 1).coerceAtMost(PROMPT_PHRASES.size)} of ${PROMPT_PHRASES.size}",
                    color = T.TextSecondary,
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(28.dp))

                // The phrase is the hero: it's what the user performs.
                AnimatedContent(
                    targetState = currentPromptIndex,
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 6 }) togetherWith
                                (fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 6 })
                    },
                    label = "phrase"
                ) { idx ->
                    Text(
                        "“${PROMPT_PHRASES[idx]}”",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        color = T.TextPrimary,
                        fontFamily = T.DisplayFont,
                        fontSize = 22.sp,
                        lineHeight = 30.sp,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("Read aloud in your natural voice", color = T.TextSecondary, fontSize = 13.sp)

                Spacer(Modifier.height(20.dp))

                // Fixed-height slot so the layout never jumps when the waveform appears.
                Box(
                    modifier = Modifier.fillMaxWidth().height(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    this@Column.AnimatedVisibility(
                        visible = isRecording,
                        enter = fadeIn(tween(220)),
                        exit = fadeOut(tween(150))
                    ) {
                        VoiceWaveform(level = level, color = Color(0xFFCFF7F4), modifier = Modifier.fillMaxWidth())
                    }
                }

                Spacer(Modifier.height(16.dp))

                RecordOrb(
                    recording = isRecording,
                    level = level,
                    enabled = !isProcessing,
                    onClick = {
                        if (!isRecording) {
                            isRecording = true
                            statusMessage = "Recording sample…"
                            errorMessage = null
                            viewModel.startVoiceEnrollmentRecording { sampleFloats ->
                                isRecording = false
                                scope.launch {
                                    val emb = viewModel.extractSpeakerEmbedding(sampleFloats)
                                    if (emb != null) {
                                        recordedEmbeddings.add(emb)
                                        statusMessage = "Sample ${currentPromptIndex + 1} captured"
                                        if (currentPromptIndex < PROMPT_PHRASES.size - 1) {
                                            currentPromptIndex++
                                        }
                                    } else {
                                        errorMessage = "Failed to process audio sample. Please try again."
                                    }
                                }
                            }
                        } else {
                            viewModel.stopVoiceEnrollmentRecording()
                        }
                    }
                )

                Spacer(Modifier.height(14.dp))
                Text(
                    if (isRecording) "Tap to finish sample" else "Tap to record sample",
                    color = T.TextSecondary,
                    fontSize = 13.sp
                )
                AnimatedVisibility(
                    visible = statusMessage.isNotEmpty(),
                    enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 },
                    exit = fadeOut(tween(150))
                ) {
                    Text(
                        statusMessage,
                        modifier = Modifier.padding(top = 8.dp),
                        color = T.Mint,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
                AnimatedVisibility(
                    visible = errorMessage != null,
                    enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 },
                    exit = fadeOut(tween(150))
                ) {
                    Text(
                        errorMessage.orEmpty(),
                        modifier = Modifier.padding(top = 8.dp),
                        color = T.Coral,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(24.dp))
            }

            // Action bar rides the ambient field: mint aurora while recording,
            // periwinkle while saving, warm only on failure.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .energyField(
                        colors = fieldColors,
                        intensity = fieldIntensity,
                        level = level,
                        driftMs = if (isRecording) 4200 else 6000
                    )
                    .navigationBarsPadding()
                    .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(T.Surface.copy(alpha = 0.6f))
                            .border(1.dp, T.Hairline, CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = true, color = T.TextSecondary),
                                onClick = {
                                    recordedEmbeddings.clear()
                                    currentPromptIndex = 0
                                    statusMessage = "Reset all samples"
                                    errorMessage = null
                                }
                            )
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Refresh, null, tint = T.TextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Reset", color = T.TextSecondary, fontSize = 14.sp)
                    }

                    val saveEnabled = recordedEmbeddings.size >= 4 && !isProcessing
                    val saveBg by animateColorAsState(
                        if (saveEnabled) T.Blue else Color.White.copy(alpha = 0.06f),
                        tween(250), label = "save-bg"
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(saveBg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = true, color = T.Ink),
                                enabled = saveEnabled,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    isProcessing = true
                                    scope.launch {
                                        val result = viewModel.processVoiceEnrollment(recordedEmbeddings.toList())
                                        isProcessing = false
                                        if (result.isValid) {
                                            statusMessage = result.message
                                            onBackClick()
                                        } else {
                                            errorMessage = result.message
                                        }
                                    }
                                }
                            ),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isProcessing) {
                            CircularProgressIndicator(color = T.Ink, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Saving profile…", color = T.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        } else {
                            Text(
                                "Save profile (${recordedEmbeddings.size}/${PROMPT_PHRASES.size})",
                                color = if (saveEnabled) T.Ink else T.TextSecondary.copy(alpha = 0.5f),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
              } // closes else block
            } // closes Column
        } // closes Box
    }

    if (showPrivacyDialog) {
        PrivacyDialog(
            onAgree = { showPrivacyDialog = false },
            onBack = onBackClick
        )
    }
}

// ───────────────────────────── Pieces ─────────────────────────────

@Composable
private fun SampleProgress(total: Int, captured: Int, current: Int) {
    val breath by rememberInfiniteTransition(label = "seg-breath").animateFloat(
        initialValue = 0.25f, targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath"
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(total) { i ->
            val fill by animateFloatAsState(
                if (i < captured) 1f else 0f,
                spring(dampingRatio = 0.7f, stiffness = 380f),
                label = "seg-$i"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(T.Hairline)
            ) {
                if (i == current && i >= captured) {
                    Box(Modifier.fillMaxSize().clip(CircleShape).background(T.Mint.copy(alpha = breath)))
                }
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(fill).clip(CircleShape).background(T.Mint)
                )
            }
        }
    }
}

/**
 * The recording orb: mint = listen, coral = stop (same grammar as the chat pill).
 * While recording, additive glow + two expanding rings react to the mic level.
 */
@Composable
private fun RecordOrb(recording: Boolean, level: Float, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "orb-scale"
    )
    val bg by animateColorAsState(if (recording) T.Coral else T.Mint, tween(300), label = "orb-bg")
    val smooth by animateFloatAsState(level, tween(90), label = "orb-level")
    val phase by rememberInfiniteTransition(label = "orb-rings").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "phase"
    )

    Box(modifier = Modifier.size(168.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (recording) {
                val c = center
                val base = 48.dp.toPx()
                val energy = 0.4f + 0.6f * smooth
                val glowR = base + 34.dp.toPx() * energy
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(T.Coral.copy(alpha = 0.26f * energy), Color.Transparent),
                        center = c, radius = glowR
                    ),
                    radius = glowR, center = c, blendMode = BlendMode.Plus
                )
                listOf(0f, 0.5f).forEach { off ->
                    val t = (phase + off) % 1f
                    val r = base + 6.dp.toPx() + t * (16.dp.toPx() + 18.dp.toPx() * smooth)
                    drawCircle(
                        color = T.Coral.copy(alpha = 0.35f * (1f - t)),
                        radius = r, center = c,
                        style = Stroke(1.5.dp.toPx())
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .size(96.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(bg)
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = true, color = T.Ink),
                    enabled = enabled,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onClick()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = recording,
                transitionSpec = {
                    (fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.6f)) togetherWith
                            (fadeOut(tween(90)) + scaleOut(tween(120), targetScale = 0.6f))
                },
                label = "orb-icon"
            ) { rec ->
                Icon(
                    imageVector = if (rec) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = if (rec) "Finish sample" else "Record sample",
                    tint = T.Ink,
                    modifier = Modifier.size(40.dp)
                )
            }
        }
    }
}

@Composable
private fun PrivacyDialog(onAgree: () -> Unit, onBack: () -> Unit) {
    AlertDialog(
        onDismissRequest = { /* force explicit choice, unchanged */ },
        icon = { Icon(Icons.Default.Lock, null, tint = T.Mint, modifier = Modifier.size(32.dp)) },
        title = {
            Text(
                "Your voice stays on this device",
                color = T.TextPrimary,
                fontFamily = T.DisplayFont,
                fontSize = 20.sp,
                textAlign = TextAlign.Center
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("What happens during enrollment:", color = T.TextSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                PrivacyPoint("What gets recorded", "4 to 5 short audio sample phrases (5–10 seconds each).")
                PrivacyPoint("What gets saved", "Mathematical feature vectors (embeddings) representing pitch and spectral characteristics. Raw audio is NOT stored.")
                PrivacyPoint("Where it gets saved", "Exclusively in app-private local storage on your device (filesDir/speaker_anchors.bin).")
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(T.Mint.copy(alpha = 0.12f))
                        .padding(12.dp)
                ) {
                    Text(
                        "100% on-device: no audio or voice vectors ever leave your device or reach any server or cloud.",
                        color = T.Mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAgree,
                colors = ButtonDefaults.buttonColors(containerColor = T.Blue, contentColor = T.Ink),
                shape = CircleShape
            ) { Text("I understand & agree") }
        },
        dismissButton = {
            TextButton(onClick = onBack) { Text("Back", color = T.TextSecondary) }
        },
        containerColor = T.Surface,
        shape = RoundedCornerShape(28.dp)
    )
}

@Composable
private fun PrivacyPoint(title: String, body: String) {
    Column(modifier = Modifier.padding(bottom = 8.dp)) {
        Text(title, color = T.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(body, color = T.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
}