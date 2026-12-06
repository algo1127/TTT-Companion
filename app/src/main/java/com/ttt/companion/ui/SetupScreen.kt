package com.ttt.companion.ui

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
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
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttt.companion.audio.AudioConfig
import com.ttt.companion.llm.DownloadState
import com.ttt.companion.llm.ModelConfig
import com.ttt.companion.llm.SetupPhase
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

// ───────────────────────────── Constants & device fit (unchanged logic) ─────────────────────────────

private const val BYTES_PER_GB = 1_073_741_824.0
private const val TTS_DOWNLOAD_GB = 0.42f
private const val MEMORY_MODEL_DOWNLOAD_GB = 0.35f
private const val STORAGE_HEADROOM_GB = 0.5f
private val MODEL_CARD_WIDTH = 220.dp

private data class SetupDeviceInfo(val ramGb: Float, val freeStorageGb: Float)

private data class DeviceFit(val hasEnoughRam: Boolean, val hasEnoughStorage: Boolean) {
    val fits: Boolean get() = hasEnoughRam && hasEnoughStorage
    val sortOrder: Int get() = when {
        fits -> 0
        hasEnoughRam -> 1
        hasEnoughStorage -> 2
        else -> 3
    }
}

private fun readSetupDeviceInfo(context: Context): SetupDeviceInfo {
    val memoryManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memoryInfo = ActivityManager.MemoryInfo()
    memoryManager.getMemoryInfo(memoryInfo)
    val freeStorageBytes = StatFs(context.filesDir.absolutePath).availableBytes
    return SetupDeviceInfo(
        ramGb = (memoryInfo.totalMem / BYTES_PER_GB).toFloat(),
        freeStorageGb = (freeStorageBytes / BYTES_PER_GB).toFloat()
    )
}

private fun fitForLlm(
    variant: ModelConfig.ModelVariant,
    whisper: AudioConfig.WhisperVariant,
    device: SetupDeviceInfo,
    memoryEnabled: Boolean
) = DeviceFit(
    hasEnoughRam = device.ramGb >= (variant.recommendedRamGb + 2.0f),
    hasEnoughStorage = device.freeStorageGb >= variant.downloadSizeGb + whisper.downloadSizeGb +
            TTS_DOWNLOAD_GB + (if (memoryEnabled) MEMORY_MODEL_DOWNLOAD_GB else 0f) + STORAGE_HEADROOM_GB
)

private fun fitForWhisper(
    variant: AudioConfig.WhisperVariant,
    llm: ModelConfig.ModelVariant,
    device: SetupDeviceInfo,
    memoryEnabled: Boolean
) = DeviceFit(
    hasEnoughRam = device.ramGb >= (maxOf(variant.recommendedRamGb, llm.recommendedRamGb) + 2.0f),
    hasEnoughStorage = device.freeStorageGb >= variant.downloadSizeGb + llm.downloadSizeGb +
            TTS_DOWNLOAD_GB + (if (memoryEnabled) MEMORY_MODEL_DOWNLOAD_GB else 0f) + STORAGE_HEADROOM_GB
)

private fun mbLabel(gb: Float) = "${(gb * 1000).roundToInt()} MB"
private fun ramLabel(gb: Float): String = if (gb < 1f) {
    "${(gb * 1000).roundToInt()} MB"
} else {
    String.format(java.util.Locale.US, "%.1f", gb)
}

// ───────────────────────────── Design tokens ─────────────────────────────

private val T = CompanionTheme
private val ENERGY_CHAT = CompanionEnergy.Thinking     // blue -> cyan
private val ENERGY_SPEECH = CompanionEnergy.Listening  // mint -> cyan
private val ENERGY_PILL = CompanionEnergy.Idle         // blue -> lavender
private val ENERGY_WARN = listOf(T.Coral, T.Pink)

// ───────────────────────────── Screen ─────────────────────────────

/**
 * Lets users choose their models and download the files needed to get started.
 */
@Composable
fun SetupScreen(viewModel: MainViewModel) {
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val selectedWhisperId by viewModel.selectedWhisperId.collectAsStateWithLifecycle()
    val selectedLlmId by viewModel.selectedLlmId.collectAsStateWithLifecycle()
    val memoryEnabled by viewModel.cognitiveMemoryEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val device = remember(context) { readSetupDeviceInfo(context) }
    val selectedWhisper = AudioConfig.WHISPER_VARIANTS.firstOrNull { it.id == selectedWhisperId }
        ?: AudioConfig.WHISPER_VARIANTS.first()
    val selectedLlm = ModelConfig.getLlmVariant(selectedLlmId)
    val llmVariants = ModelConfig.LLM_VARIANTS.filter { !it.isSpecialist }
    val orderedLlmVariants = remember(device, selectedWhisperId, memoryEnabled) {
        llmVariants.sortedWith(
            compareBy<ModelConfig.ModelVariant> {
                fitForLlm(it, selectedWhisper, device, memoryEnabled).sortOrder
            }.thenByDescending { it.isRecommended }
                .thenBy { it.recommendedRamGb }
                .thenBy { it.downloadSizeGb }
        )
    }
    val orderedWhisperVariants = remember(device, selectedLlmId, memoryEnabled) {
        AudioConfig.WHISPER_VARIANTS.sortedWith(
            compareBy<AudioConfig.WhisperVariant> {
                fitForWhisper(it, selectedLlm, device, memoryEnabled).sortOrder
            }.thenByDescending { it.isRecommended }
                .thenBy { it.recommendedRamGb }
                .thenBy { it.downloadSizeGb }
        )
    }
    val recommendedLlmId = orderedLlmVariants.firstOrNull {
        it.isRecommended && fitForLlm(it, selectedWhisper, device, memoryEnabled).fits
    }?.id
    val recommendedWhisperId = orderedWhisperVariants.firstOrNull {
        it.isRecommended && fitForWhisper(it, selectedLlm, device, memoryEnabled).fits
    }?.id

    val downloading = downloadState as? DownloadState.Downloading
    val rawProgress = downloading?.let { (it.progressPct / 100f).coerceIn(0f, 1f) } ?: 0f
    val progress by animateFloatAsState(rawProgress, tween(400), label = "progress")

    val totalGb = selectedLlm.downloadSizeGb.toFloat() + selectedWhisper.downloadSizeGb.toFloat() +
            TTS_DOWNLOAD_GB + (if (memoryEnabled) MEMORY_MODEL_DOWNLOAD_GB else 0f)
    val neededGb = totalGb + STORAGE_HEADROOM_GB
    val hasStorage = device.freeStorageGb >= neededGb

    val speechListState = rememberLazyListState()
    val llmListState = rememberLazyListState()
    LaunchedEffect(Unit) {
        orderedWhisperVariants.indexOfFirst { it.id == selectedWhisperId }
            .takeIf { it > 0 }?.let { speechListState.scrollToItem(it) }
        orderedLlmVariants.indexOfFirst { it.id == selectedLlmId }
            .takeIf { it > 0 }?.let { llmListState.scrollToItem(it) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(T.Surface, T.Ink)))
    ) {
        // Top action bar for quick access to Settings & User Profile during setup
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp)
                .zIndex(10f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { viewModel.setScreen(MainViewModel.Screen.USER) }) {
                Icon(Icons.Default.Person, contentDescription = "User Profile", tint = Color.White)
            }
            IconButton(onClick = { viewModel.setScreen(MainViewModel.Screen.SETTINGS) }) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color.White)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 220.dp)
        ) {
            Hero(busy = downloading != null, busySubtitle = downloading?.label.orEmpty())

            Spacer(Modifier.height(20.dp))
            Reveal(500) { DeviceStrip(device) }

            Spacer(Modifier.height(28.dp))
            Reveal(600) {
                Column {
                    SectionHeader("Speech recognition", "Turns what you say into text")
                    LazyRow(
                        state = speechListState,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp)
                    ) {
                        items(orderedWhisperVariants, key = { it.id }) { variant ->
                            ModelOptionCard(
                                name = variant.displayName,
                                description = variant.description,
                                sizeLabel = variant.sizeLabel,
                                ramLabel = ramLabel(variant.recommendedRamGb),
                                accent = T.Mint,
                                energy = ENERGY_SPEECH,
                                isSelected = variant.id == selectedWhisperId,
                                badge = if (variant.id == recommendedWhisperId)
                                    CardBadge("Best for this phone", false) else null,
                                fit = fitForWhisper(variant, selectedLlm, device, memoryEnabled),
                                onSelect = { viewModel.selectWhisperModel(variant.id) }
                            )
                        }
                    }
                }
            }

            Reveal(700) {
                Column {
                    SectionHeader("Chat model", "The model you'll talk to")
                    LazyRow(
                        state = llmListState,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp)
                    ) {
                        items(orderedLlmVariants, key = { it.id }) { variant ->
                            val badge = when {
                                variant.isRecommended -> CardBadge("Recommended", false)
                                !variant.isSpecialist &&
                                        (variant.displayName.contains("7B", ignoreCase = true) || variant.isReasoning) ->
                                    CardBadge("Not recommended", true)
                                variant.id == recommendedLlmId -> CardBadge("Best for this phone", false)
                                else -> null
                            }
                            ModelOptionCard(
                                name = variant.displayName,
                                description = variant.description,
                                sizeLabel = variant.sizeLabel,
                                ramLabel = ramLabel(variant.recommendedRamGb),
                                accent = T.Blue,
                                energy = ENERGY_CHAT,
                                isSelected = variant.id == selectedLlmId,
                                badge = badge,
                                fit = fitForLlm(variant, selectedWhisper, device, memoryEnabled),
                                onSelect = { viewModel.selectLlmModel(variant.id) }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Reveal(800) {
                DownloadPlan(
                    currentPhase = downloading?.phase,
                    llm = selectedLlm,
                    whisper = selectedWhisper,
                    memoryEnabled = memoryEnabled
                )
            }
        }

        BottomBar(
            state = downloadState,
            totalGb = totalGb,
            neededGb = neededGb,
            hasStorage = hasStorage,
            progress = progress,
            onStart = { viewModel.startDownload() },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

// ───────────────────────────── Entrance + hero ─────────────────────────────

@Composable
private fun Reveal(delayMs: Int, content: @Composable () -> Unit) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = visibleState,
        enter = fadeIn(tween(600, delayMs)) +
                slideInVertically(tween(700, delayMs, FastOutSlowInEasing)) { it / 14 }
    ) { content() }
}

/** Left-aligned greeting. It resolves from blur into focus, like text being "thought" into place. */
@Composable
private fun Hero(busy: Boolean, busySubtitle: String) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val reveal by animateFloatAsState(
        if (entered) 1f else 0f,
        tween(1200, 100, FastOutSlowInEasing),
        label = "hero-reveal"
    )
    val hue by rememberInfiniteTransition(label = "hero-hue").animateFloat(
        0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "hue"
    )
    val m = 0.5f + 0.5f * sin((2.0 * PI * hue).toFloat())
    val heroBrush = Brush.linearGradient(
        listOf(lerp(T.Blue, T.Lavender, m), lerp(T.Lavender, T.Pink, m), lerp(T.Pink, T.Blue, m))
    )

    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 28.dp)) {
        Crossfade(targetState = busy, animationSpec = tween(350), label = "hero-copy") { isBusy ->
            Column {
                Text(
                    if (isBusy) "Getting things ready" else "Set up your companion",
                    modifier = Modifier
                        .graphicsLayer { alpha = reveal }
                        .then(
                            if (reveal < 1f) Modifier.blur((18f * (1f - reveal)).dp, BlurredEdgeTreatment.Unbounded)
                            else Modifier
                        ),
                    style = TextStyle(
                        brush = heroBrush,
                        fontFamily = T.DisplayFont,
                        fontSize = 36.sp,
                        lineHeight = 41.sp,
                        letterSpacing = (-0.8).sp,
                        fontWeight = FontWeight.Normal
                    )
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    if (isBusy) busySubtitle else "Choose the models that run on your phone. You can change them later.",
                    modifier = Modifier.graphicsLayer { alpha = reveal },
                    color = T.TextSecondary,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DeviceStrip(device: SetupDeviceInfo) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(T.Surface)
                .border(1.dp, T.Hairline, CircleShape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Memory, null, tint = T.TextSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("${device.ramGb.roundToInt()} GB RAM", color = T.TextPrimary, fontSize = 13.sp)
            Spacer(Modifier.width(16.dp))
            Icon(Icons.Default.Storage, null, tint = T.TextSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("${device.freeStorageGb.roundToInt()} GB free", color = T.TextPrimary, fontSize = 13.sp)
        }
        Text(
            "Estimated for this device",
            modifier = Modifier.padding(top = 8.dp, start = 6.dp),
            color = T.TextSecondary.copy(alpha = 0.65f),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun SectionHeader(title: String, hint: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(
            title,
            color = T.TextPrimary,
            fontFamily = T.DisplayFont,
            fontSize = 19.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.2).sp
        )
        Text(hint, modifier = Modifier.padding(top = 2.dp), color = T.TextSecondary, fontSize = 13.sp)
    }
}

// ───────────────────────────── Model cards ─────────────────────────────

private data class CardBadge(val text: String, val warning: Boolean)

/**
 * Card height comes from its content, and the name and description reserve a fixed number of
 * lines, so every card in a row is the same height at any font scale and nothing is clipped.
 */
@Composable
private fun ModelOptionCard(
    name: String,
    description: String,
    sizeLabel: String,
    ramLabel: String,
    accent: Color,
    energy: List<Color>,
    isSelected: Boolean,
    badge: CardBadge?,
    fit: DeviceFit,
    onSelect: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val select by animateFloatAsState(if (isSelected) 1f else 0f, tween(320), label = "card-select")
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "card-scale"
    )
    val shape = RoundedCornerShape(26.dp)
    val fitLabel = when {
        !fit.hasEnoughRam -> "May need more RAM"
        !fit.hasEnoughStorage -> "Needs more storage"
        else -> "Fits this phone"
    }

    Box(
        modifier = Modifier
            .width(MODEL_CARD_WIDTH)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(lerp(T.Surface, T.Navy, select))
            .border(1.dp, lerp(T.Hairline, accent.copy(alpha = 0.35f), select), shape)
            .then(
                if (select > 0.01f) Modifier.energyField(
                    colors = energy,
                    intensity = select * 0.8f,
                    scrimAlpha = 0f,
                    driftMs = 5200
                ) else Modifier
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = accent),
                onClick = onSelect
            )
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    name,
                    modifier = Modifier.weight(1f),
                    color = T.TextPrimary,
                    fontFamily = T.DisplayFont,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(10.dp))
                SelectionDot(isSelected, select, accent)
            }

            Spacer(Modifier.height(10.dp))
            Box(Modifier.heightIn(min = 20.dp)) {
                if (badge != null) {
                    val c = if (badge.warning) T.Coral else accent
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (badge.warning) Icons.Default.ErrorOutline else Icons.Default.AutoAwesome,
                            null, tint = c, modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(badge.text, color = c, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(if (fit.fits) accent else T.Coral)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    fitLabel,
                    color = if (fit.fits) T.TextSecondary else T.Coral,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                description,
                color = T.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                minLines = 4,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(T.Hairline))
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column {
                    Text(sizeLabel, color = T.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("download", color = T.TextSecondary, fontSize = 11.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("~$ramLabel GB", color = T.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("RAM", color = T.TextSecondary, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun SelectionDot(isSelected: Boolean, select: Float, accent: Color) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize()
                .border(1.5.dp, lerp(Color.White.copy(alpha = 0.22f), accent, select), CircleShape)
        )
        AnimatedVisibility(
            visible = isSelected,
            enter = scaleIn(spring(Spring.DampingRatioMediumBouncy)) + fadeIn(),
            exit = scaleOut() + fadeOut()
        ) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Check, null, tint = T.Ink, modifier = Modifier.size(15.dp))
            }
        }
    }
}

// ───────────────────────────── Download plan ─────────────────────────────

private data class PlanStep(
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val size: String,
    val phase: SetupPhase
)

private enum class StepState { Pending, Active, Done }

@Composable
private fun DownloadPlan(
    currentPhase: SetupPhase?,
    llm: ModelConfig.ModelVariant,
    whisper: AudioConfig.WhisperVariant,
    memoryEnabled: Boolean
) {
    val steps = buildList {
        add(PlanStep(Icons.Default.AutoAwesome, "Chat model", llm.displayName, llm.sizeLabel, SetupPhase.LLM))
        if (memoryEnabled) {
            add(PlanStep(Icons.Default.Memory, "Memory model", "Qwen 0.5B", mbLabel(MEMORY_MODEL_DOWNLOAD_GB), SetupPhase.LLM))
        }
        add(PlanStep(Icons.Default.Mic, "Speech recognition", whisper.displayName, whisper.sizeLabel, SetupPhase.STT))
        add(PlanStep(Icons.Default.RecordVoiceOver, "Speech output", "Kokoro", mbLabel(TTS_DOWNLOAD_GB), SetupPhase.TTS))
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(
            "What gets downloaded",
            color = T.TextPrimary,
            fontFamily = T.DisplayFont,
            fontSize = 19.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.2).sp
        )
        Spacer(Modifier.height(16.dp))
        steps.forEachIndexed { index, step ->
            val state = when {
                currentPhase != null && step.phase == currentPhase -> StepState.Active
                currentPhase != null && step.phase.ordinal < currentPhase.ordinal -> StepState.Done
                else -> StepState.Pending
            }
            val isLast = index == steps.lastIndex
            val lineColor by animateColorAsState(
                if (state == StepState.Done) T.Mint.copy(alpha = 0.6f) else T.Hairline,
                tween(400), label = "line"
            )
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Column(
                    modifier = Modifier.width(32.dp).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    StepNode(step.icon, state)
                    if (!isLast) {
                        Box(
                            Modifier.weight(1f).padding(vertical = 4.dp).width(2.dp)
                                .clip(CircleShape).background(lineColor)
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Row(
                    modifier = Modifier.weight(1f).padding(bottom = if (isLast) 0.dp else 22.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            step.title,
                            color = if (state == StepState.Active) T.Blue else T.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(step.detail, color = T.TextSecondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(step.size, color = T.TextSecondary, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun StepNode(icon: ImageVector, state: StepState) {
    val fill by animateColorAsState(
        if (state == StepState.Done) T.Mint else Color.Transparent,
        tween(300), label = "node-fill"
    )
    val borderColor by animateColorAsState(
        when (state) {
            StepState.Pending -> Color.White.copy(alpha = 0.18f)
            StepState.Active -> T.Blue
            StepState.Done -> T.Mint
        },
        tween(300), label = "node-border"
    )
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        if (state == StepState.Active) {
            val pulse = rememberInfiniteTransition(label = "node-pulse")
            val s by pulse.animateFloat(
                1f, 1.6f,
                infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing)),
                label = "node-scale"
            )
            val a by pulse.animateFloat(
                0.45f, 0f,
                infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing)),
                label = "node-alpha"
            )
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { scaleX = s; scaleY = s; alpha = a }
                    .background(T.Blue, CircleShape)
            )
        }
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(fill).border(1.5.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (state == StepState.Done) Icons.Default.Check else icon,
                contentDescription = null,
                tint = when (state) {
                    StepState.Done -> T.Ink
                    StepState.Active -> T.Blue
                    StepState.Pending -> T.TextSecondary.copy(alpha = 0.7f)
                },
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

// ───────────────────────────── Bottom pill ─────────────────────────────

private enum class BarMode { Idle, Downloading, Failed, Working }

/**
 * The single action surface. It breathes while waiting, gathers presence while downloading
 * (its fill is the progress), and turns coral if something fails.
 */
@Composable
private fun BottomBar(
    state: DownloadState,
    totalGb: Float,
    neededGb: Float,
    hasStorage: Boolean,
    progress: Float,
    onStart: () -> Unit,
    modifier: Modifier = Modifier
) {
    val mode = when (state) {
        is DownloadState.Idle -> BarMode.Idle
        is DownloadState.Downloading -> BarMode.Downloading
        is DownloadState.Failed -> BarMode.Failed
        else -> BarMode.Working
    }
    val breath by rememberInfiniteTransition(label = "bar-breath").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath"
    )
    val fieldColors = when (mode) {
        BarMode.Idle -> ENERGY_PILL
        BarMode.Downloading -> ENERGY_CHAT
        BarMode.Failed -> ENERGY_WARN
        BarMode.Working -> ENERGY_PILL
    }
    val fieldIntensity = when (mode) {
        BarMode.Idle -> 0.14f + 0.10f * breath          // calm pulse, not a beacon
        BarMode.Downloading -> 0.45f + 0.35f * progress // gathers as the download advances
        BarMode.Failed -> 0.45f
        BarMode.Working -> 0.40f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .energyField(
                colors = fieldColors,
                intensity = fieldIntensity,
                driftMs = if (mode == BarMode.Downloading) 3800 else 6000
            )
            .navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 20.dp)
    ) {
        Crossfade(targetState = mode, animationSpec = tween(300), label = "bar-mode") { m ->
            when (m) {
                BarMode.Idle -> Column {
                    if (!hasStorage) {
                        Text(
                            "Needs ${"%.1f".format(neededGb)} GB free storage",
                            modifier = Modifier.padding(start = 12.dp, bottom = 12.dp),
                            color = T.Coral, fontSize = 13.sp, fontWeight = FontWeight.Medium
                        )
                    }
                    EnergyPill(ENERGY_PILL, intensity = 0.30f + 0.15f * breath, onClick = onStart) {
                        Icon(Icons.Default.CloudDownload, null, tint = T.TextPrimary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(16.dp))
                        Text("Download models", color = T.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        Text("%.1f GB".format(totalGb), color = T.TextSecondary, fontSize = 14.sp)
                    }
                }

                BarMode.Downloading -> {
                    val d = state as? DownloadState.Downloading
                    EnergyPill(ENERGY_CHAT, intensity = 0.8f, fill = progress) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                d?.label.orEmpty(),
                                color = T.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if (d != null) {
                                Text(
                                    "${"%.1f".format(d.mbReceived)} / ${if (d.mbTotal > 0) "%.1f".format(d.mbTotal) else "?"} MB",
                                    color = T.TextSecondary, fontSize = 12.sp
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "${(progress * 100).roundToInt()}%",
                            color = T.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Medium
                        )
                    }
                }

                BarMode.Failed -> {
                    val reason = (state as? DownloadState.Failed)?.reason.orEmpty()
                    Column {
                        Text(
                            "Download failed. $reason",
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            color = T.Coral, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        EnergyPill(ENERGY_WARN, intensity = 0.7f, onClick = onStart) {
                            Icon(Icons.Default.Refresh, null, tint = T.TextPrimary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(16.dp))
                            Text("Try again", color = T.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                BarMode.Working -> EnergyPill(ENERGY_PILL, intensity = 0.6f) {
                    CircularProgressIndicator(color = T.Blue, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Finishing up", color = T.TextSecondary, fontSize = 17.sp)
                }
            }
        }
    }
}

@Composable
private fun EnergyPill(
    colors: List<Color>,
    intensity: Float,
    modifier: Modifier = Modifier,
    fill: Float? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(32.dp)
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.97f else 1f,
        spring(dampingRatio = 0.6f, stiffness = 700f),
        label = "pill-scale"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(T.Surface.copy(alpha = 0.94f))
            .border(1.dp, T.Hairline, shape)
            .energyField(colors = colors, intensity = intensity, scrimAlpha = 0f, driftMs = 4200)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = true, color = colors[0]),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onClick()
                    }
                ) else Modifier
            )
    ) {
        if (fill != null) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(fill.coerceIn(0f, 1f)).background(
                    Brush.horizontalGradient(
                        listOf(colors[0].copy(alpha = 0.28f), colors[1].copy(alpha = 0.28f))
                    )
                )
            )
        }
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}
