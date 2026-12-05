package com.ttt.companion.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttt.companion.llm.LlmService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private val T = CompanionTheme

// Drawer keeps its original look for now.
private val PANEL_BG = Color(0xCC000000)

@Composable
fun VrmScreen(viewModel: MainViewModel) {
    val messages     by viewModel.messages.collectAsStateWithLifecycle()
    val isLoading    by viewModel.isLoading.collectAsStateWithLifecycle()
    val modelState   by viewModel.modelState.collectAsStateWithLifecycle()
    val vrmUrl       by viewModel.vrmUrl.collectAsStateWithLifecycle()
    val idleAnimUrl  by viewModel.idleAnimUrl.collectAsStateWithLifecycle()
    val vrmActive    by viewModel.vrmActive.collectAsStateWithLifecycle()
    val vrmLoading   by viewModel.vrmLoading.collectAsStateWithLifecycle()
    val isCameraLocked by viewModel.isCameraLocked.collectAsStateWithLifecycle()
    val characterName by viewModel.customName.collectAsStateWithLifecycle()
    val userName     by viewModel.userName.collectAsStateWithLifecycle()
    val isSpeaking   by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val audioAmplitude by viewModel.audioAmplitude.collectAsStateWithLifecycle()
    val audioState   by viewModel.audioState.collectAsStateWithLifecycle()
    val llmStatus    by viewModel.llmLoadingStatus.collectAsStateWithLifecycle()
    val vrmStatus    by viewModel.vrmLoadingStatus.collectAsStateWithLifecycle()
    val showStats    by viewModel.showPerformanceStats.collectAsStateWithLifecycle()
    val selectedImage by viewModel.selectedImagePath.collectAsStateWithLifecycle()
    val isMultimodal by viewModel.isMultimodal.collectAsStateWithLifecycle()
    val environmentBrightness by viewModel.environmentBrightness.collectAsStateWithLifecycle()
    val currentExpression by viewModel.currentExpression.collectAsStateWithLifecycle()

    val cameraData   = remember { viewModel.loadCameraPosition() }

    VrmScreenContent(
        messages = messages,
        isLoading = isLoading,
        isGenerating = isLoading,
        modelState = modelState,
        vrmUrl = vrmUrl,
        idleAnimUrl = idleAnimUrl,
        vrmActive = vrmActive,
        vrmLoading = vrmLoading,
        isCameraLocked = isCameraLocked,
        currentExpression = currentExpression,
        characterName = characterName,
        userName = userName,
        isSpeaking = isSpeaking,
        // NOTE: this drives the waveform for BOTH the mic and the companion's voice.
        // If audioAmplitude only reflects TTS output, expose a mic level from the recorder
        // (0f..1f RMS) and pass it here while audioState is Recording.
        audioAmplitude = audioAmplitude,
        audioState = audioState,
        llmStatus = llmStatus,
        vrmStatus = vrmStatus,
        engineName = viewModel.engineName,
        computeUnit = viewModel.computeUnit,
        showStats = showStats,
        cameraData = cameraData,
        selectedImage = selectedImage,
        isMultimodal = isMultimodal,
        environmentBrightness = environmentBrightness,
        onSendMessage = { viewModel.sendMessage(it) },
        onToggleMic = { viewModel.toggleMic() },
        onToggleCameraLock = { viewModel.toggleCameraLock() },
        onVrmLoaded = { viewModel.onVrmLoaded() },
        onVrmError = { viewModel.onVrmError(it) },
        onCameraMoved = { rx, ry, zoom -> viewModel.saveCameraPosition(rx, ry, zoom) },
        onSetScreen = { viewModel.setScreen(it) },
        onStartVrm = { viewModel.startVrm() },
        onSkipVrm = { viewModel.skipVrm() },
        onPickImage = { viewModel.setSelectedImage(it) }
    )
}

/** One place that decides what the companion is doing, so light, label and input all agree. */
internal enum class VoiceState { Idle, Starting, Listening, Transcribing, Thinking, Speaking }

internal enum class PrimaryMode { Mic, Send, Stop }

internal fun VoiceState.glowColors(): List<Color> = when (this) {
    VoiceState.Idle, VoiceState.Starting -> CompanionEnergy.Idle
    VoiceState.Listening -> CompanionEnergy.Listening
    VoiceState.Transcribing -> CompanionEnergy.Transcribing
    VoiceState.Thinking -> CompanionEnergy.Thinking
    VoiceState.Speaking -> CompanionEnergy.Speaking
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction



@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VrmScreenContent(
    messages: List<com.ttt.companion.model.ChatMessage>,
    isLoading: Boolean,
    isGenerating: Boolean,
    modelState: LlmService.LoadState,
    vrmUrl: String?,
    idleAnimUrl: String?,
    vrmActive: Boolean,
    vrmLoading: Boolean,
    isCameraLocked: Boolean,
    currentExpression: com.ttt.companion.model.ExpressionEvent? = null,
    characterName: String,
    userName: String,
    isSpeaking: Boolean,
    audioAmplitude: Float = 0.0f,
    audioState: MainViewModel.AudioState,
    llmStatus: String,
    vrmStatus: String,
    engineName: String,
    computeUnit: String,
    showStats: Boolean,
    cameraData: FloatArray?,
    selectedImage: String?,
    isMultimodal: Boolean,
    environmentBrightness: Float,
    onSendMessage: (String) -> Unit,
    onToggleMic: () -> Unit,
    onToggleCameraLock: () -> Unit,
    onVrmLoaded: () -> Unit,
    onVrmError: (String) -> Unit,
    onCameraMoved: (Float, Float, Float) -> Unit,
    onSetScreen: (MainViewModel.Screen) -> Unit,
    onStartVrm: () -> Unit,
    onSkipVrm: () -> Unit,
    onPickImage: (String?) -> Unit
) {
    var expanded  by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val ready = modelState == LlmService.LoadState.Ready
    val llmLoading = modelState is LlmService.LoadState.Loading
    val isStartingUp = vrmLoading || llmLoading
    val isBusy = isLoading || isSpeaking || audioState != MainViewModel.AudioState.Idle
    val hasImage = selectedImage != null

    val voiceState = when {
        isStartingUp -> VoiceState.Starting
        audioState is MainViewModel.AudioState.Recording -> VoiceState.Listening
        audioState is MainViewModel.AudioState.Transcribing -> VoiceState.Transcribing
        isLoading -> VoiceState.Thinking
        isSpeaking || audioState is MainViewModel.AudioState.Speaking -> VoiceState.Speaking
        else -> VoiceState.Idle
    }

    // Startup progress stays visible briefly after finishing so the checkmarks land.
    var showStartup by remember { mutableStateOf(false) }
    LaunchedEffect(isStartingUp) {
        if (isStartingUp) showStartup = true else { delay(900); showStartup = false }
    }

    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { onPickImage(it.toString()) }
    }

    LaunchedEffect(Unit) { onStartVrm() }

    val isImeVisible = WindowInsets.isImeVisible
    LaunchedEffect(isImeVisible) {
        if (isImeVisible) expanded = false
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length, expanded) {
        if (expanded && messages.isNotEmpty()) listState.animateScrollToItem(0)
    }
    BackHandler(enabled = expanded) { expanded = false }

    val placeholder = when {
        ready -> "Say something"
        isStartingUp -> "Starting up…"
        else -> "Chat model not loaded"
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = isCameraLocked,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = PANEL_BG,
                drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                modifier = Modifier
                    .fillMaxHeight()
                    .width(280.dp)
                    .statusBarsPadding()
            ) {
                Spacer(Modifier.height(48.dp))
                Text("MENU", modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                HorizontalDivider(modifier = Modifier.padding(horizontal = 28.dp), color = Color.White.copy(alpha = 0.1f))
                Spacer(Modifier.height(16.dp))

                NavigationDrawerItem(
                    label = { Text(userName.uppercase(), color = Color.White) },
                    selected = false,
                    onClick = { scope.launch { drawerState.close(); onSetScreen(MainViewModel.Screen.USER) } },
                    icon = { Icon(Icons.Default.Person, null, tint = Color(0xFF6699FF)) },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
                NavigationDrawerItem(
                    label = { Text(characterName.uppercase(), color = Color.White) },
                    selected = false,
                    onClick = { scope.launch { drawerState.close(); onSetScreen(MainViewModel.Screen.CHARACTER) } },
                    icon = { Icon(Icons.Default.Face, null, tint = Color(0xFFFF6666)) },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
                NavigationDrawerItem(
                    label = { Text("SETTINGS", color = Color.White) },
                    selected = false,
                    onClick = { scope.launch { drawerState.close(); onSetScreen(MainViewModel.Screen.SETTINGS) } },
                    icon = { Icon(Icons.Default.Settings, null, tint = Color.LightGray) },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )

                Spacer(Modifier.weight(1f))

                Column(
                    modifier = Modifier
                        .padding(28.dp)
                        .alpha(0.6f)
                ) {
                    Text("SYSTEM INFO", color = Color(0xFF6699FF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Engine: $engineName", color = Color.White, fontSize = 11.sp)
                    Text("Backend: $computeUnit", color = Color.White, fontSize = 11.sp)
                    Text("MinSDK: 27 | Target: 36", color = Color.Gray, fontSize = 9.sp)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(T.Surface, T.Ink)))
        ) {
            val sheetMax = maxHeight * 0.4f
            val sheetMaxPx = with(LocalDensity.current) { sheetMax.toPx() }
            val sheetProgress = remember { Animatable(0f) }
            var dragging by remember { mutableStateOf(false) }
            LaunchedEffect(expanded) {
                if (!dragging) sheetProgress.animateTo(
                    if (expanded) 1f else 0f,
                    spring(dampingRatio = 0.8f, stiffness = 380f, visibilityThreshold = 0.001f)
                )
            }

            // Godot 3D view
            if (vrmActive) {
                GodotVrmView(
                    modelPath = vrmUrl,
                    idleAnimPath = idleAnimUrl,
                    isSpeaking = isSpeaking,
                    audioAmplitude = audioAmplitude,
                    isCameraLocked = isCameraLocked,
                    environmentBrightness = environmentBrightness,
                    isGenerating = isGenerating,
                    initialCameraData = cameraData,
                    currentExpression = currentExpression,
                    modifier = Modifier.fillMaxSize(),
                    onLoaded = onVrmLoaded,
                    onError = onVrmError,
                    onCameraMoved = onCameraMoved
                )
            }

            // While things load, a soft living glow where the avatar will appear.
            // It's light, not a curtain: nothing else on screen is blocked.
            StartupAura(active = isStartingUp, modifier = Modifier.fillMaxSize())

            if (sheetProgress.value > 0.01f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f * sheetProgress.value))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { expanded = false }
                )
            }

            // Top controls
            GlassIconButton(
                icon = Icons.Default.Menu,
                contentDescription = "Menu",
                tint = T.TextPrimary,
                onClick = { scope.launch { drawerState.open() } },
                modifier = Modifier.statusBarsPadding().padding(12.dp).align(Alignment.TopStart)
            )
            GlassIconButton(
                icon = if (isCameraLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                contentDescription = if (isCameraLocked) "Unlock camera" else "Lock camera",
                tint = if (isCameraLocked) T.Blue else T.TextPrimary,
                enabled = ready && !isBusy,
                onClick = onToggleCameraLock,
                modifier = Modifier.statusBarsPadding().padding(12.dp).align(Alignment.TopEnd)
            )

            val energyIntensity = when (voiceState) {
                VoiceState.Idle -> 0.12f          // calm ambient wash, your image 4 left
                VoiceState.Starting -> 0.30f
                VoiceState.Listening -> 0.35f + 0.5f * audioAmplitude.coerceIn(0f, 1f)
                VoiceState.Transcribing -> 0.50f
                VoiceState.Thinking -> 0.65f
                VoiceState.Speaking -> 0.35f + 0.5f * audioAmplitude.coerceIn(0f, 1f)
            }

            // Bottom stack: status, caption or history, startup progress, input
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .energyField(
                        colors = voiceState.glowColors(),
                        intensity = energyIntensity,
                        level = audioAmplitude,
                        driftMs = if (voiceState == VoiceState.Thinking) 3800 else 6000
                    )
                    .windowInsetsPadding(
                        if (isImeVisible) WindowInsets.ime else WindowInsets.navigationBars
                    )
            ) {
                // Drag handle: follows the finger, flings settle with a spring.
                if (!isImeVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { delta ->
                                    scope.launch {
                                        sheetProgress.snapTo((sheetProgress.value - delta / sheetMaxPx).coerceIn(0f, 1f))
                                    }
                                },
                                onDragStarted = { dragging = true },
                                onDragStopped = { velocity ->
                                    dragging = false
                                    val open = when {
                                        velocity < -600f -> true
                                        velocity > 600f -> false
                                        else -> sheetProgress.value > 0.5f
                                    }
                                    expanded = open
                                    scope.launch {
                                        sheetProgress.animateTo(
                                            if (open) 1f else 0f,
                                            spring(dampingRatio = 0.8f, stiffness = 380f, visibilityThreshold = 0.001f)
                                        )
                                    }
                                }
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { expanded = !expanded }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.width(36.dp).height(4.dp).clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.3f + 0.2f * sheetProgress.value))
                        )
                    }
                }

                // One list, two presentations. Collapsed: the newest reply, preview-sized, floating
                // on the field. Expanded: full history, same element now row-sized at the bottom.
                // Nothing is ever rendered twice, so nothing can ever duplicate.
                val p = sheetProgress.value.coerceIn(0f, 1f)
                var previewHeightPx by remember { mutableFloatStateOf(56.dp.value * 3f) }
                LaunchedEffect(listState) {
                    snapshotFlow { listState.layoutInfo.visibleItemsInfo }.collect { visible ->
                        if (sheetProgress.value < 0.02f) {
                            visible.firstOrNull()?.let { previewHeightPx = it.size.toFloat() }
                        }
                    }
                }
                val listHeight = with(LocalDensity.current) {
                    val sheetMaxPx = sheetMax.toPx()
                    (previewHeightPx + (sheetMaxPx - previewHeightPx) * p).toDp()
                }
                val shadowBlur = with(LocalDensity.current) { 12.dp.toPx() }

                LazyColumn(
                    state = listState,
                    reverseLayout = true,                 // newest at the bottom; height alone does the reveal
                    userScrollEnabled = expanded,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(listHeight)
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .background(T.Surface.copy(alpha = 0.97f * p)),   // surface darkens in as you go
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp * p)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                "Say hello to $characterName",
                                color = T.TextSecondary,
                                fontFamily = T.DisplayFont,
                                fontSize = 20.sp,
                                lineHeight = 28.sp,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                    }
                    itemsIndexed(messages.asReversed()) { idx, msg ->
                        val isUser = msg.role == "user"
                        when {
                            isUser -> Column(
                                Modifier.fillMaxWidth().graphicsLayer { alpha = if (idx == 0) 1f else p },
                                horizontalAlignment = Alignment.End
                            ) {
                                Text(
                                    msg.content,
                                    modifier = Modifier
                                        .widthIn(max = 280.dp)
                                        .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                                        .background(T.Navy)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    color = T.TextPrimary, fontSize = 15.sp, lineHeight = 21.sp
                                )
                                if (msg.hasImage) {
                                    Icon(Icons.Default.Image, null, tint = T.Blue, modifier = Modifier.padding(top = 4.dp).size(16.dp))
                                }
                            }

                            idx == 0 -> Column(Modifier.fillMaxWidth(lerp(1f, 0.92f, p))) {
                                // The morphing element: preview typography at p=0, history row at p=1.
                                Text(
                                    msg.content,
                                    modifier = Modifier.padding(horizontal = lerp(8f, 0f, p).dp),
                                    color = T.TextPrimary,
                                    fontFamily = T.DisplayFont,
                                    fontSize = lerp(20f, 15f, p).sp,
                                    lineHeight = lerp(28f, 22f, p).sp,
                                    maxLines = if (p < 0.35f) 4 else Int.MAX_VALUE,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(shadow = Shadow(color = T.Ink.copy(alpha = 0.9f), blurRadius = shadowBlur))
                                )
                                if (showStats && msg.performanceStats != null) {
                                    var showDetail by remember { mutableStateOf(false) }
                                    if (showDetail) PerformanceStatsDialog(msg.performanceStats) { showDetail = false }
                                    Text(
                                        "${msg.performanceStats.totalTime} ms, ${"%.1f".format(msg.performanceStats.tokensPerSec)} t/s",
                                        color = T.Blue.copy(alpha = 0.8f * p),
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(top = 4.dp).clickable { showDetail = true }
                                    )
                                }
                            }

                            else -> Column(
                                Modifier.fillMaxWidth().graphicsLayer { alpha = p },   // the rest just appears
                                horizontalAlignment = Alignment.Start
                            ) {
                                Text(msg.content, modifier = Modifier.fillMaxWidth(0.92f), color = T.TextPrimary, fontSize = 15.sp, lineHeight = 22.sp)
                                if (showStats && msg.performanceStats != null) {
                                    var showDetail by remember { mutableStateOf(false) }
                                    if (showDetail) PerformanceStatsDialog(msg.performanceStats) { showDetail = false }
                                    Text(
                                        "${msg.performanceStats.totalTime} ms, ${"%.1f".format(msg.performanceStats.tokensPerSec)} t/s",
                                        color = T.Blue.copy(alpha = 0.8f),
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(top = 4.dp).clickable { showDetail = true }
                                    )
                                }
                            }
                        }
                    }
                }



                // Startup progress, integrated above the input
                AnimatedVisibility(
                    visible = showStartup,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    StartupCard(
                        showAvatar = vrmActive || vrmLoading,
                        avatarDone = !vrmLoading,
                        avatarDetail = vrmStatus,
                        modelDone = !llmLoading,
                        modelDetail = llmStatus,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)
                    )
                }

                // Attached image chip
                AnimatedVisibility(visible = hasImage, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Row(
                        modifier = Modifier
                            .padding(start = 20.dp, top = 8.dp)
                            .clip(CircleShape)
                            .background(T.Surface.copy(alpha = 0.9f))
                            .border(1.dp, T.Hairline, CircleShape)
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Image, null, tint = T.Blue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Image attached", color = T.TextPrimary, fontSize = 13.sp)
                        IconButton(onClick = { onPickImage(null) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, "Remove image", tint = T.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                InputPill(
                    text = inputText,
                    onTextChange = { inputText = it },
                    placeholder = placeholder,
                    ready = ready,
                    isBusy = isBusy,
                    hasImage = hasImage,
                    isMultimodal = isMultimodal,
                    voiceState = voiceState,
                    level = audioAmplitude,
                    onAttach = { imageLauncher.launch("image/*") },
                    onSend = { onSendMessage(inputText); inputText = "" },
                    onPrimary = {
                        if (isBusy) onToggleMic()
                        else if (inputText.isNotBlank() || hasImage) { onSendMessage(inputText); inputText = "" }
                        else onToggleMic()
                    },
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)
                )
            }
        }
    }
}

// ───────────────────────────── Input pill ─────────────────────────────

@Composable
internal fun StateText(label: String, accent: Color, fontSize: TextUnit = 16.sp) {
    val sweep by rememberInfiniteTransition(label = "state-shimmer").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "sweep"
    )
    val x = -300f + 1200f * sweep
    Text(
        text = label,
        fontSize = fontSize,
        style = TextStyle(
            brush = Brush.linearGradient(
                colors = listOf(T.TextSecondary, accent, T.TextSecondary),
                start = Offset(x, 0f),
                end = Offset(x + 300f, 0f)
            )
        )
    )
}

@Composable
internal fun InputPill(
    text: String,
    onTextChange: (String) -> Unit,
    placeholder: String,
    ready: Boolean,
    isBusy: Boolean,
    hasImage: Boolean,
    isMultimodal: Boolean,
    voiceState: VoiceState,
    level: Float,
    onAttach: () -> Unit,
    onSend: () -> Unit,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryMode = when {
        isBusy -> PrimaryMode.Stop
        text.isNotBlank() || hasImage -> PrimaryMode.Send
        else -> PrimaryMode.Mic
    }
    val fieldEnabled = ready && !isBusy
    val shape = RoundedCornerShape(32.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .background(T.Surface.copy(alpha = 0.92f))
            .border(1.dp, T.Hairline, shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isMultimodal) {
            val attachEnabled = ready && !isBusy
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = true, color = T.TextPrimary),
                        enabled = attachEnabled,
                        onClick = onAttach
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Attach image",
                    tint = when {
                        !attachEnabled -> Color(0xFF555566)
                        hasImage -> T.Blue
                        else -> T.TextPrimary
                    },
                    modifier = Modifier.size(26.dp)
                )
            }
        } else {
            Spacer(Modifier.width(10.dp))
        }

        Box(
            modifier = Modifier.weight(1f).height(44.dp).padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Crossfade(targetState = voiceState, animationSpec = tween(220), label = "pill-center") { s ->
                when (s) {
                    VoiceState.Listening ->
                        VoiceWaveform(level = level, color = Color(0xFFCFF7F4), modifier = Modifier.fillMaxWidth())
                    VoiceState.Speaking ->
                        VoiceWaveform(level = level, color = T.Pink, modifier = Modifier.fillMaxWidth())
                    VoiceState.Transcribing ->
                        StateText("Transcribing…", T.Lavender)
                    VoiceState.Thinking ->
                        StateText("Thinking…", T.Blue)
                    else ->
                        BasicTextField(
                            value = text,
                            onValueChange = onTextChange,
                            enabled = fieldEnabled,
                            singleLine = true,
                            textStyle = TextStyle(color = T.TextPrimary, fontSize = 16.sp),
                            cursorBrush = SolidColor(T.Blue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                if (fieldEnabled && (text.isNotBlank() || hasImage)) onSend()
                            }),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (text.isEmpty()) {
                                        Text(placeholder, color = T.TextSecondary.copy(alpha = 0.7f), fontSize = 16.sp, maxLines = 1)
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                }
            }
        }

        PrimaryButton(mode = primaryMode, enabled = ready, onClick = onPrimary)
    }
}

@Composable
internal fun PrimaryButton(mode: PrimaryMode, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val pressed by interaction.collectIsPressedAsState()

    // M3E motion physics: spatial spring for scale.
    val scale by animateFloatAsState(
        if (pressed) 0.90f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "primary-scale"
    )
    val bg by animateColorAsState(
        when {
            !enabled -> Color.White.copy(alpha = 0.06f)
            mode == PrimaryMode.Mic -> T.Mint
            mode == PrimaryMode.Send -> T.Blue
            else -> T.Coral.copy(alpha = 0.22f)
        },
        tween(250), label = "primary-bg"
    )
    val fg by animateColorAsState(
        when {
            !enabled -> Color(0xFF555566)
            mode == PrimaryMode.Mic -> T.Ink
            mode == PrimaryMode.Send -> T.Ink
            else -> T.Coral
        },
        tween(250), label = "primary-fg"
    )
    Box(
        modifier = Modifier
            .size(46.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = fg),
                enabled = enabled,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                (fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.6f)) togetherWith
                (fadeOut(tween(90)) + scaleOut(tween(120), targetScale = 0.6f))
            },
            label = "primary-icon"
        ) { m ->
            Icon(
                imageVector = when (m) {
                    PrimaryMode.Mic -> Icons.Default.Mic
                    PrimaryMode.Send -> Icons.AutoMirrored.Filled.Send
                    PrimaryMode.Stop -> Icons.Default.Stop
                },
                contentDescription = when (m) {
                    PrimaryMode.Mic -> "Start listening"
                    PrimaryMode.Send -> "Send"
                    PrimaryMode.Stop -> "Stop"
                },
                tint = fg,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
internal fun VoiceWaveform(level: Float, color: Color, modifier: Modifier = Modifier) {
    val barCount = 28
    val heights = remember { FloatArray(barCount) }
    val gains = remember { FloatArray(barCount) { 0.75f + 0.25f * Random.nextFloat() } }
    val phases = remember { FloatArray(barCount) { Random.nextFloat() * 2f * PI.toFloat() } }
    var tick by remember { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(level)

    LaunchedEffect(Unit) {
        var smooth = 0f
        while (true) {
            withFrameMillis { now ->
                val time = now / 1000f
                val target = latest.coerceIn(0f, 1f)
                smooth += (target - smooth) * (if (target > smooth) 0.5f else 0.16f)
                for (i in 0 until barCount) {
                    val pos = (i + 0.5f) / barCount
                    val env = sin(PI * pos).toFloat().pow(0.65f)
                    val wobble = 0.6f + 0.4f * (0.5f + 0.5f * sin(time * (3f + gains[i] * 4f) + phases[i]))
                    val targetH = (0.14f + 0.86f * smooth.pow(0.7f) * wobble) * env * gains[i]
                    val cur = heights[i]
                    heights[i] = cur + (targetH - cur) * (if (targetH > cur) 0.45f else 0.2f)
                }
                tick = time
            }
        }
    }

    Canvas(modifier.height(32.dp)) {
        if (tick < 0f) return@Canvas
        val cluster = size.width * 0.6f
        val step = cluster / barCount
        val startX = (size.width - cluster) / 2f
        val minH = 4.dp.toPx()
        val cy = size.height / 2f
        for (i in 0 until barCount) {
            val v = heights[i].coerceIn(0f, 1f)
            val h = minH + (size.height - minH) * v
            val x = startX + step * (i + 0.5f)
            drawLine(
                color = color.copy(alpha = 0.5f + 0.5f * v),
                start = Offset(x, cy - h / 2f),
                end = Offset(x, cy + h / 2f),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}



// ───────────────────────────── Loading, integrated ─────────────────────────────

@Composable
internal fun StartupCard(
    showAvatar: Boolean,
    avatarDone: Boolean,
    avatarDetail: String,
    modelDone: Boolean,
    modelDetail: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(T.Surface.copy(alpha = 0.88f))
            .border(1.dp, T.Hairline, RoundedCornerShape(24.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (showAvatar) StartupRow("Avatar", avatarDetail, avatarDone, T.Pink)
        StartupRow("Chat model", modelDetail, modelDone, T.Blue)
    }
}

@Composable
private fun StartupRow(label: String, detail: String, done: Boolean, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Crossfade(targetState = done, animationSpec = tween(300), label = "row-state") { isDone ->
                if (isDone) {
                    Icon(Icons.Default.Check, null, tint = T.Mint, modifier = Modifier.size(20.dp))
                } else {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = T.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (!done && detail.isNotBlank()) {
                Text(detail, color = T.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Soft breathing colour behind the avatar while loading. Fades away once everything is ready. */
@Composable
internal fun StartupAura(active: Boolean, modifier: Modifier = Modifier) {
    val strength by animateFloatAsState(if (active) 1f else 0f, tween(1000), label = "aura-strength")
    if (strength <= 0.01f) return

    val transition = rememberInfiniteTransition(label = "aura")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing)),
        label = "aura-drift"
    )
    val breath by transition.animateFloat(
        initialValue = 0.75f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "aura-breath"
    )
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height * 0.42f)
        val r = size.minDimension * 0.62f
        val blobs = listOf(
            Triple(T.Blue, 0.00f, 0.34f),
            Triple(T.Lavender, 0.33f, 0.28f),
            Triple(T.Pink, 0.66f, 0.24f)
        )
        blobs.forEach { (color, phase, alpha) ->
            val a = (2.0 * PI * (t + phase)).toFloat()
            val p = Offset(c.x + cos(a) * r * 0.22f, c.y + sin(a) * r * 0.18f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(color.copy(alpha = alpha * strength * breath), Color.Transparent),
                    center = p,
                    radius = r
                ),
                radius = r,
                center = p
            )
        }
    }
}

// ───────────────────────────── Small pieces ─────────────────────────────

@Composable
internal fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.92f else 1f,
        spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "glass-scale"
    )
    Box(
        modifier = modifier
            .size(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(T.Surface.copy(alpha = 0.55f))
            .border(1.dp, T.Hairline, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = tint),
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(22.dp)
        )
    }
}