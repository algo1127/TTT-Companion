package com.ttt.companion.ui

import android.annotation.SuppressLint
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttt.companion.llm.LlmService
import kotlinx.coroutines.launch

// Standard translucent black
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
    // UI State
    var expanded     by remember { mutableStateOf(false) }
    var inputText    by remember { mutableStateOf("") }
    val listState    = rememberLazyListState()

    val panelHeight by animateDpAsState(
        targetValue = if (expanded) 300.dp else 0.dp,
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "panelHeight"
    )

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val pulseAlpha by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    // Load VRM on entry
    LaunchedEffect(Unit) {
        onStartVrm()
    }

    // Auto-scroll messages
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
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

                // Debug / System Info Section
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
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF1A1A2E))) {

            // Godot 3D View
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

            // Side Menu Toggle (Top Start)
            IconButton(
                onClick = { scope.launch { drawerState.open() } },
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(8.dp)
                    .align(Alignment.TopStart)
            ) {
                Icon(Icons.Default.Menu, "Menu", tint = Color.White)
            }

            // Loading Overlays
            if (vrmLoading) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .background(Color(0xFFFF6666).copy(alpha = 0.1f), RoundedCornerShape(40.dp))
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.ViewInAr, null, tint = Color(0xFFFF6666), modifier = Modifier.size(40.dp).alpha(pulseAlpha))
                        }
                        Spacer(Modifier.height(24.dp))
                        Text("MANIFESTING AVATAR", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text(vrmStatus, color = Color.Gray, fontSize = 10.sp)
                    }
                }
            } else if (modelState is LlmService.LoadState.Loading) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .background(Color(0xFF6699FF).copy(alpha = 0.1f), RoundedCornerShape(40.dp))
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Memory, null, tint = Color(0xFF6699FF), modifier = Modifier.size(40.dp).alpha(pulseAlpha))
                        }
                        Spacer(Modifier.height(24.dp))
                        Text("IGNITING LOCAL AI", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text(llmStatus, color = Color.Gray, fontSize = 10.sp)
                    }
                }
            }

            // Bottom overlay bar
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(PANEL_BG)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount < -10) expanded = true
                                if (dragAmount > 10) expanded = false
                            }
                        }
                        .clickable { expanded = !expanded }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = if (panelHeight > 10.dp) 0.5f else 0.3f))
                    )
                }

                // Image Preview if selected
                if (selectedImage != null && panelHeight > 10.dp) {
                    Box(
                        modifier = Modifier
                            .padding(16.dp)
                            .size(60.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                    ) {
                        Icon(Icons.Default.Image, null, tint = Color.White, modifier = Modifier.align(Alignment.Center))
                        IconButton(
                            onClick = { onPickImage(null) },
                            modifier = Modifier.align(Alignment.TopEnd).size(20.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        ) {
                            Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }

                if (panelHeight > 2.dp) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(panelHeight)
                            .alpha((panelHeight / 300.dp).coerceIn(0f, 1f))
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            items(messages) { msg ->
                                val isUser = msg.role == "user"
                                
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "${if (isUser) userName else characterName}: ${msg.content}", 
                                        color = if (isUser) Color.White else Color(0xFFB0C8FF), 
                                        fontSize = 13.sp, 
                                        modifier = Modifier.fillMaxWidth(), 
                                        textAlign = if (isUser) TextAlign.End else TextAlign.Start
                                    )
                                    if (isUser && msg.hasImage) {
                                        Icon(
                                            Icons.Default.Image, 
                                            null, 
                                            tint = Color(0xFF6699FF), 
                                            modifier = Modifier.size(16.dp).align(Alignment.End).padding(top = 2.dp, bottom = 2.dp)
                                        )
                                    }
                                    
                                    if (!isUser && showStats && msg.performanceStats != null) {
                                        var showDetail by remember { mutableStateOf(false) }
                                        if (showDetail) {
                                            PerformanceStatsDialog(msg.performanceStats) { showDetail = false }
                                        }
                                        
                                        Text(
                                            text = "${msg.performanceStats.totalTime}ms | ${"%.1f".format(msg.performanceStats.tokensPerSec)} t/s",
                                            color = Color(0xFF6699FF).copy(alpha = 0.7f),
                                            fontSize = 9.sp,
                                            modifier = Modifier
                                                .align(Alignment.Start)
                                                .padding(top = 2.dp)
                                                .clickable { showDetail = true }
                                        )
                                    }
                                }
                            }
                            if (isLoading) {
                                item {
                                    Text(text = "$characterName is thinking...", color = Color(0xFF6699FF), fontSize = 12.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, modifier = Modifier.alpha(pulseAlpha))
                                }
                            }
                            if (audioState is MainViewModel.AudioState.Speaking) {
                                item {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = Color(0xFFFF6666), modifier = Modifier.size(14.dp).alpha(pulseAlpha))
                                        Spacer(Modifier.width(4.dp))
                                        Text(text = "$characterName is speaking...", color = Color(0xFFFF6666), fontSize = 12.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, modifier = Modifier.alpha(pulseAlpha))
                                    }
                                }
                            }
                            if (audioState is MainViewModel.AudioState.Recording) {
                                item {
                                    Text(text = "Listening...", color = Color(0xFFFF4444), fontSize = 12.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, modifier = Modifier.alpha(pulseAlpha))
                                }
                            }
                            if (audioState is MainViewModel.AudioState.Transcribing) {
                                item {
                                    Text(text = "Transcribing...", color = Color(0xFFB0C8FF), fontSize = 12.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, modifier = Modifier.alpha(pulseAlpha))
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isBusy = isLoading || isSpeaking || audioState != MainViewModel.AudioState.Idle
                    val ready = modelState == LlmService.LoadState.Ready
                    
                    val imageLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent()
                    ) { uri ->
                        uri?.let { onPickImage(it.toString()) }
                    }

                    if (isMultimodal) {
                        IconButton(
                            onClick = { imageLauncher.launch("image/*") },
                            enabled = ready && !isBusy
                        ) {
                            Icon(
                                Icons.Default.AddPhotoAlternate,
                                "Attach Image",
                                tint = if (selectedImage != null) Color(0xFF6699FF) else Color.White
                            )
                        }
                    }

                    OutlinedTextField(
                        value = inputText, onValueChange = { inputText = it; if (!expanded) expanded = true },
                        modifier = Modifier.weight(1f), placeholder = { Text("Say something...", color = Color(0xFF666666)) },
                        enabled = ready && !isBusy, singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color(0xFF6699FF), unfocusedBorderColor = Color(0xFF333344), focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color(0xFF6699FF))
                    )
                    IconButton(onClick = {
                        if (isBusy) onToggleMic()
                        else if (inputText.isNotBlank() || selectedImage != null) { onSendMessage(inputText); inputText = "" }
                        else onToggleMic()
                    }, enabled = ready) {
                        val icon = when {
                            isBusy -> Icons.Default.Stop
                            inputText.isNotBlank() || selectedImage != null -> Icons.AutoMirrored.Filled.Send
                            else -> Icons.Default.Mic
                        }
                        Icon(imageVector = icon, contentDescription = null, tint = if (ready) (if (isBusy) Color(0xFFFF6666) else if (inputText.isNotBlank() || selectedImage != null) Color(0xFF6699FF) else Color.White) else Color(0xFF333333))
                    }
                    IconButton(onClick = onToggleCameraLock, enabled = ready && !isBusy) {
                        Icon(imageVector = if (isCameraLocked) Icons.Default.Lock else Icons.Default.LockOpen, contentDescription = null, tint = if (isCameraLocked) Color(0xFF6699FF) else Color(0xFFFF4444))
                    }
                }
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}
