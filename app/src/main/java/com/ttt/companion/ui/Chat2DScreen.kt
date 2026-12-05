package com.ttt.companion.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttt.companion.llm.LlmService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val T = CompanionTheme
private val PANEL_BG = Color(0xCC000000) // drawer keeps its original look, same as VrmScreen

@Composable
fun Chat2DScreen(viewModel: MainViewModel) {
    val messages     by viewModel.messages.collectAsStateWithLifecycle()
    val isLoading    by viewModel.isLoading.collectAsStateWithLifecycle()
    val modelState   by viewModel.modelState.collectAsStateWithLifecycle()
    val characterName by viewModel.customName.collectAsStateWithLifecycle()
    val userName     by viewModel.userName.collectAsStateWithLifecycle()
    val isSpeaking   by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val audioState   by viewModel.audioState.collectAsStateWithLifecycle()
    val audioAmplitude by viewModel.audioAmplitude.collectAsStateWithLifecycle()
    val llmStatus    by viewModel.llmLoadingStatus.collectAsStateWithLifecycle()
    val showStats    by viewModel.showPerformanceStats.collectAsStateWithLifecycle()
    val selectedImage by viewModel.selectedImagePath.collectAsStateWithLifecycle()
    val isMultimodal by viewModel.isMultimodal.collectAsStateWithLifecycle()

    Chat2DScreenContent(
        messages = messages,
        isLoading = isLoading,
        modelState = modelState,
        characterName = characterName,
        userName = userName,
        isSpeaking = isSpeaking,
        audioState = audioState,
        audioAmplitude = audioAmplitude,
        llmStatus = llmStatus,
        engineName = viewModel.engineName,
        computeUnit = viewModel.computeUnit,
        showStats = showStats,
        selectedImage = selectedImage,
        isMultimodal = isMultimodal,
        onSendMessage = { viewModel.sendMessage(it) },
        onToggleMic = { viewModel.toggleMic() },
        onSetScreen = { viewModel.setScreen(it) },
        onPickImage = { viewModel.setSelectedImage(it) }
    )
}

@Composable
fun Chat2DScreenContent(
    messages: List<com.ttt.companion.model.ChatMessage>,
    isLoading: Boolean,
    modelState: LlmService.LoadState,
    characterName: String,
    userName: String,
    isSpeaking: Boolean,
    audioState: MainViewModel.AudioState,
    audioAmplitude: Float,
    llmStatus: String,
    engineName: String,
    computeUnit: String,
    showStats: Boolean,
    selectedImage: String?,
    isMultimodal: Boolean,
    onSendMessage: (String) -> Unit,
    onToggleMic: () -> Unit,
    onSetScreen: (MainViewModel.Screen) -> Unit,
    onPickImage: (String?) -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val ready = modelState == LlmService.LoadState.Ready
    val llmLoading = modelState is LlmService.LoadState.Loading
    val isBusy = isLoading || isSpeaking || audioState != MainViewModel.AudioState.Idle
    val hasImage = selectedImage != null

    // Same single source of truth as VrmScreen: light, pill and field all agree.
    val voiceState = when {
        llmLoading -> VoiceState.Starting
        audioState is MainViewModel.AudioState.Recording -> VoiceState.Listening
        audioState is MainViewModel.AudioState.Transcribing -> VoiceState.Transcribing
        isLoading -> VoiceState.Thinking
        isSpeaking || audioState is MainViewModel.AudioState.Speaking -> VoiceState.Speaking
        else -> VoiceState.Idle
    }
    val energyIntensity = when (voiceState) {
        VoiceState.Idle -> 0.12f
        VoiceState.Starting -> 0.30f
        VoiceState.Listening -> 0.35f + 0.5f * audioAmplitude.coerceIn(0f, 1f)
        VoiceState.Transcribing -> 0.50f
        VoiceState.Thinking -> 0.65f
        VoiceState.Speaking -> 0.35f + 0.5f * audioAmplitude.coerceIn(0f, 1f)
    }

    var showStartup by remember { mutableStateOf(false) }
    LaunchedEffect(llmLoading) {
        if (llmLoading) showStartup = true else { delay(900); showStartup = false }
    }

    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { onPickImage(it.toString()) }
    }

    // Follow streaming growth, not just new messages.
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = PANEL_BG,
                drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                modifier = Modifier.fillMaxHeight().width(280.dp).statusBarsPadding()
            ) {
                Spacer(Modifier.height(48.dp))
                Text("MENU", modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                HorizontalDivider(modifier = Modifier.padding(horizontal = 28.dp), color = Color.White.copy(alpha = 0.1f))
                Spacer(Modifier.height(16.dp))
                NavigationDrawerItem(
                    label = { Text(userName.uppercase(), color = Color.White) },
                    selected = false,
                    onClick = { scope.launch { drawerState.close(); onSetScreen(MainViewModel.Screen.USER) } },
                    icon = { Icon(Icons.Default.Person, null, tint = T.Blue) },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
                NavigationDrawerItem(
                    label = { Text(characterName.uppercase(), color = Color.White) },
                    selected = false,
                    onClick = { scope.launch { drawerState.close(); onSetScreen(MainViewModel.Screen.CHARACTER) } },
                    icon = { Icon(Icons.Default.Face, null, tint = T.Coral) },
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
                Column(modifier = Modifier.padding(28.dp).alpha(0.6f)) {
                    Text("SYSTEM INFO", color = T.Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Engine: $engineName", color = Color.White, fontSize = 11.sp)
                    Text("Backend: $computeUnit", color = Color.White, fontSize = 11.sp)
                    Text("MinSDK: 27 | Target: 36", color = Color.Gray, fontSize = 9.sp)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(T.Surface, T.Ink)))
        ) {
            // Light, not a curtain: ambient aura while the model loads, nothing blocked.
            StartupAura(active = llmLoading, modifier = Modifier.fillMaxSize())

            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                // Quiet header instead of the letterspaced sci-fi top bar.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        icon = Icons.Default.Menu,
                        contentDescription = "Menu",
                        tint = T.TextPrimary,
                        onClick = { scope.launch { drawerState.open() } }
                    )
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            characterName,
                            color = T.TextPrimary,
                            fontFamily = T.DisplayFont,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("LOCAL AI COMPANION", color = T.TextSecondary, fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    items(messages) { msg ->
                        // animateItem(): foundation 1.7+. On older versions drop the modifier.
                        ChatBubble(msg, msg.role == "user", showStats, Modifier.animateItem())
                    }
                }

                // Bottom stack rides the same energy field as the Vrm screen.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .energyField(
                            colors = voiceState.glowColors(),
                            intensity = energyIntensity,
                            level = audioAmplitude,
                            driftMs = if (voiceState == VoiceState.Thinking) 3800 else 6000
                        )
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    AnimatedVisibility(
                        visible = showStartup,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        StartupCard(
                            showAvatar = false,
                            avatarDone = true,
                            avatarDetail = "",
                            modelDone = !llmLoading,
                            modelDetail = llmStatus,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)
                        )
                    }

                    AnimatedVisibility(
                        visible = hasImage,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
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
                        placeholder = when {
                            ready -> "Say something"
                            llmLoading -> "Starting up…"
                            else -> "Chat model not loaded"
                        },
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
}

@Composable
fun ChatBubble(
    msg: com.ttt.companion.model.ChatMessage,
    isUser: Boolean,
    showStats: Boolean,
    modifier: Modifier = Modifier
) {
    var showDetail by remember { mutableStateOf(false) }
    if (showDetail && msg.performanceStats != null) {
        PerformanceStatsDialog(msg.performanceStats) { showDetail = false }
    }

    // Same bubble grammar as HistorySheet: user = navy tail bubble, companion = plain text.
    if (isUser) {
        Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Text(
                msg.content,
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .background(T.Navy)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = T.TextPrimary,
                fontSize = 15.sp,
                lineHeight = 21.sp
            )
            if (msg.hasImage) {
                Icon(Icons.Default.Image, null, tint = T.Blue, modifier = Modifier.padding(top = 4.dp).size(16.dp))
            }
        }
    } else {
        Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
            Text(
                msg.content,
                modifier = Modifier.fillMaxWidth(0.92f),
                color = T.TextPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp
            )
            if (showStats && msg.performanceStats != null) {
                Text(
                    text = "${msg.performanceStats.totalTime} ms, ${"%.1f".format(msg.performanceStats.tokensPerSec)} t/s",
                    color = T.Blue.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp).clickable { showDetail = true }
                )
            }
        }
    }
}

@Composable
fun PerformanceStatsDialog(stats: com.ttt.companion.model.PerformanceStats, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = T.Surface,
        title = { Text("Inference details", color = T.TextPrimary, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatRow("Engine", stats.engine)
                StatRow("Backend", stats.backend)
                StatRow("Time to first token", "${stats.ttft} ms")
                StatRow("Total generation time", "${stats.totalTime} ms")
                StatRow("Token count", "${stats.tokenCount}")
                StatRow("Average speed", "${"%.2f".format(stats.tokensPerSec)} tok/s")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = T.Blue) } }
    )
}

@Composable
fun StatRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = T.TextSecondary, fontSize = 12.sp)
        Text(value, color = T.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
