package com.ttt.companion.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ttt.companion.audio.AudioConfig
import com.ttt.companion.audio.AudioDownloadManager
import com.ttt.companion.audio.SpeakerRecognitionService
import com.ttt.companion.audio.SttService
import com.ttt.companion.audio.TtsService
import com.ttt.companion.audio.VadAudioPipeline
import com.ttt.companion.audio.VoiceRecorder
import com.ttt.companion.llm.DownloadState
import com.ttt.companion.llm.LlmService
import com.ttt.companion.llm.ModelDownloader
import com.ttt.companion.llm.SetupPhase
import com.ttt.companion.model.ChatMessage
import com.ttt.companion.model.defaultCharacter
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import com.ttt.companion.vrm.VrmAssetHelper

class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        private const val TAG = "MainViewModel"
        private val EXPR_REGEX = Regex("\\[expr:([a-zA-Z_]+)]")
        private val TOOL_CALL_REGEX = Regex("<tool_call>[\\s\\S]*?</tool_call>")
        private val QUOTE_REGEX = Regex("[\"\u201c\u201d]")
        private val PUNCT_REGEX = Regex("([.!?])(?=\\p{L})")

        private fun cleanForTts(text: String): String {
            return text
                .replace(EXPR_REGEX, "")
                .replace(TOOL_CALL_REGEX, "")
                .replace(QUOTE_REGEX, "")
                .replace(PUNCT_REGEX, "$1 ")
                .trim()
        }
    }

    private val downloader    = ModelDownloader(app)
    private val audioDl       = AudioDownloadManager(app)
    private val llm           = LlmService(app)
    private val sttService    = SttService(app)
    private val ttsService    = TtsService(app)
    private val voiceRecorder = VoiceRecorder(app)
    private val speakerService = SpeakerRecognitionService(app)
    private val vadPipeline   = VadAudioPipeline(app, sttService, speakerService)
    private val memoryManager = com.ttt.companion.memory.MemoryManager(app)
    private val toolRouter    = com.ttt.companion.tools.ToolRouter(app)

    private val _continuedConversationEnabled = MutableStateFlow(
        app.getSharedPreferences("voice_prefs", Application.MODE_PRIVATE)
            .getBoolean("continued_conv", false)
    )
    val continuedConversationEnabled = _continuedConversationEnabled.asStateFlow()

    private val _hasVoiceProfileEnrolled = MutableStateFlow(false)
    val hasVoiceProfileEnrolled = _hasVoiceProfileEnrolled.asStateFlow()

    private val _vrmUrl = MutableStateFlow<String?>(null)
    val vrmUrl = _vrmUrl.asStateFlow()

    private val _idleAnimUrl = MutableStateFlow<String?>(null)
    val idleAnimUrl = _idleAnimUrl.asStateFlow()

    private val _vrmActive = MutableStateFlow(true)
    val vrmActive = _vrmActive.asStateFlow()

    private val _vrmLoading = MutableStateFlow(true)
    val vrmLoading = _vrmLoading.asStateFlow()

    private val _isCameraLocked = MutableStateFlow(
        app.getSharedPreferences("vrm_prefs", Application.MODE_PRIVATE)
            .getBoolean("cam_locked", false)
    )
    val isCameraLocked = _isCameraLocked.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking = _isSpeaking.asStateFlow()

    private val _audioAmplitude = MutableStateFlow(0.0f)
    val audioAmplitude = _audioAmplitude.asStateFlow()

    private val _currentExpression = MutableStateFlow<com.ttt.companion.model.ExpressionEvent?>(null)
    val currentExpression = _currentExpression.asStateFlow()
    private val expressionId = AtomicLong()

    fun triggerExpression(name: String, intensity: Float = 1.0f, duration: Float = 2.0f) {
        _currentExpression.value = com.ttt.companion.model.ExpressionEvent(
            name = name,
            intensity = intensity,
            duration = duration,
            id = expressionId.incrementAndGet()
        )
    }

    enum class AppMode { UNSET, MODE_2D, MODE_3D }
    private val _appMode = MutableStateFlow(AppMode.UNSET)
    val appMode = _appMode.asStateFlow()

    private val _useLegacyTestScreen = MutableStateFlow(
        app.getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .getBoolean("use_legacy_test", false)
    )
    val useLegacyTestScreen = _useLegacyTestScreen.asStateFlow()

    private val _userName = MutableStateFlow(
        app.getSharedPreferences("user_prefs", Application.MODE_PRIVATE)
            .getString("user_name", "User") ?: "User"
    )
    val userName = _userName.asStateFlow()

    enum class Screen { VRM, SETTINGS, PROFILE, CHARACTER, TEST, USER, VOICE_ENROLLMENT }
    private val _currentScreen = MutableStateFlow(Screen.VRM)
    val currentScreen = _currentScreen.asStateFlow()

    val character = defaultCharacter(app.filesDir)

    private val _customName = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getString("char_name", character.name) ?: character.name
    )
    val customName = _customName.asStateFlow()

    private val _customPrompt = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getString("char_prompt", getPromptBody(character.systemPrompt)) ?: getPromptBody(character.systemPrompt)
    )
    val customPrompt = _customPrompt.asStateFlow()

    private val _customVoiceId = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getInt("char_voice_id", character.ttsVoiceId)
    )
    val customVoiceId = _customVoiceId.asStateFlow()

    private val _customVoiceLang = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getString("char_voice_lang", character.ttsLang) ?: character.ttsLang
    )
    val customVoiceLang = _customVoiceLang.asStateFlow()

    private val _ttsSpeed = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getFloat("char_tts_speed", 1.1f)
    )
    val ttsSpeed = _ttsSpeed.asStateFlow()

    private val _ttsPitch = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getFloat("char_tts_pitch", 1.0f)
    )
    val ttsPitch = _ttsPitch.asStateFlow()

    private val _ttsFormant = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getFloat("char_tts_formant", 1.0f)
    )
    val ttsFormant = _ttsFormant.asStateFlow()

    private val _customContextSize = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getInt("llm_context_size", 4096)
    )
    val customContextSize = _customContextSize.asStateFlow()

    private val _selectedLlmId = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getString("llm_model_id", com.ttt.companion.llm.ModelConfig.DEFAULT_LLM.id) ?: com.ttt.companion.llm.ModelConfig.DEFAULT_LLM.id
    )
    val selectedLlmId = _selectedLlmId.asStateFlow()

    private val _isMultimodal = MutableStateFlow(
        com.ttt.companion.llm.ModelConfig.getLlmVariant(_selectedLlmId.value).isMultimodal
    )
    val isMultimodal = _isMultimodal.asStateFlow()

    private val _selectedWhisperId = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getString("whisper_model_id", AudioConfig.DEFAULT_WHISPER.id) ?: AudioConfig.DEFAULT_WHISPER.id
    )
    val selectedWhisperId = _selectedWhisperId.asStateFlow()

    private val _keepOldModels = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getBoolean("keep_old_models", true)
    )
    val keepOldModels = _keepOldModels.asStateFlow()

    private val _showPerformanceStats = MutableStateFlow(
        app.getSharedPreferences("debug_prefs", Application.MODE_PRIVATE)
            .getBoolean("show_perf_stats", true)
    )
    val showPerformanceStats = _showPerformanceStats.asStateFlow()

    private val _environmentBrightness = MutableStateFlow(
        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getFloat("environment_brightness", 0.7f)
    )
    val environmentBrightness = _environmentBrightness.asStateFlow()

    fun setEnvironmentBrightness(brightness: Float) {
        _environmentBrightness.value = brightness
        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .edit()
            .putFloat("environment_brightness", brightness)
            .apply()
    }

    private val _presencePenalty = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getFloat("presence_penalty", 0.6f)
    )
    val presencePenalty = _presencePenalty.asStateFlow()

    private val _reasoningEnabled = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getBoolean("reasoning_enabled", false)
    )
    val reasoningEnabled = _reasoningEnabled.asStateFlow()

    private val _reasoningThreshold = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getInt("reasoning_threshold", 150)
    )
    val reasoningThreshold = _reasoningThreshold.asStateFlow()

    private val _useOfficialNudge = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getBoolean("use_official_nudge", false)
    )
    val useOfficialNudge = _useOfficialNudge.asStateFlow()

    private val _cognitiveMemoryEnabled = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getBoolean("cognitive_memory_enabled", false)
    )
    val cognitiveMemoryEnabled = _cognitiveMemoryEnabled.asStateFlow()

    private val _longTermMemoryEnabled = MutableStateFlow(
        app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .getBoolean("long_term_memory_enabled", false)
    )
    val longTermMemoryEnabled = _longTermMemoryEnabled.asStateFlow()

    private val _parallelTtsEnabled = MutableStateFlow(
        app.getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .getBoolean("parallel_tts", false)
    )
    val parallelTtsEnabled = _parallelTtsEnabled.asStateFlow()

    private val _useSystemPromptCache = MutableStateFlow(
        app.getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .getBoolean("use_system_prompt_cache", true)
    )
    val useSystemPromptCache = _useSystemPromptCache.asStateFlow()

    private val _visionResolution = MutableStateFlow(
        app.getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .getInt("vision_resolution", 512)
    )
    val visionResolution = _visionResolution.asStateFlow()

    private val _nudgeType = MutableStateFlow(
        run {
            val stored = app.getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
                .getString("nudge_type", LlmService.NudgeType.NO_THINK.name)
            LlmService.NudgeType.entries.find { it.name == stored } ?: LlmService.NudgeType.NO_THINK
        }
    )
    val nudgeType = _nudgeType.asStateFlow()

    // --- Voice Lab (Blending) ---
    private val _useBlending = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getBoolean("use_blending", false)
    )
    val useBlending = _useBlending.asStateFlow()

    private val _voiceA = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getInt("blend_voice_a", 37) // Alpha
    )
    val voiceA = _voiceA.asStateFlow()

    private val _voiceB = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getInt("blend_voice_b", 2) // Bella
    )
    val voiceB = _voiceB.asStateFlow()

    private val _blendRatio = MutableStateFlow(
        app.getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .getFloat("blend_ratio", 0.6f)
    )
    val blendRatio = _blendRatio.asStateFlow()

    // Build the full system prompt dynamically.
    private var fullSystemPrompt: String = buildFullPrompt(_customName.value, _customPrompt.value)

    // --- Setup / download state ---------------------------------------------

    private val _downloadState = MutableStateFlow<DownloadState>(
        if (allModelsReady()) DownloadState.Done else DownloadState.Idle
    )
    val downloadState = _downloadState.asStateFlow()

    // --- LLM state ----------------------------------------------------------

    private val _messages  = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages = _messages.asStateFlow()

    private val _selectedImagePath = MutableStateFlow<String?>(null)
    val selectedImagePath = _selectedImagePath.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private var chatJob: kotlinx.coroutines.Job? = null

    private val _modelState = MutableStateFlow<LlmService.LoadState>(LlmService.LoadState.Idle)
    val modelState = _modelState.asStateFlow()

    private val _llmLoadingStatus = MutableStateFlow("Initializing system...")
    val llmLoadingStatus = _llmLoadingStatus.asStateFlow()

    val engineName: String get() = llm.engineName
    val computeUnit: String get() = llm.computeUnit

    private val _vrmLoadingStatus = MutableStateFlow("Waking engine...")
    val vrmLoadingStatus = _vrmLoadingStatus.asStateFlow()

    private val _memories = MutableStateFlow<List<com.ttt.companion.memory.MemoryEntry>>(emptyList())
    val memories = _memories.asStateFlow()

    // --- Audio state --------------------------------------------------------

    sealed class AudioState {
        data object Idle         : AudioState()
        data object Recording    : AudioState()
        data object Transcribing : AudioState()
        data object Speaking     : AudioState()
        data class  Error(val msg: String) : AudioState()
    }

    private val _audioState = MutableStateFlow<AudioState>(AudioState.Idle)
    val audioState = _audioState.asStateFlow()

    private val _sttReady = MutableStateFlow(false)
    val sttReady = _sttReady.asStateFlow()

    private val _ttsReady = MutableStateFlow(false)
    val ttsReady = _ttsReady.asStateFlow()

    val hasMicPermission: Boolean
        get() = voiceRecorder.hasMicPermission()

    // --- Init ---------------------------------------------------------------

    init {
        ttsService.setAmplitudeListener { amp ->
            _audioAmplitude.value = amp
        }
        voiceRecorder.setAmplitudeListener { amp ->
            _audioAmplitude.value = amp
        }
        vadPipeline.setAmplitudeListener { amp ->
            if (_audioState.value == AudioState.Recording) _audioAmplitude.value = amp
        }
        vadPipeline.setOnUtteranceStateChangedListener { state ->
            _audioState.value = when (state) {
                VadAudioPipeline.UtteranceState.LISTENING -> AudioState.Recording
                VadAudioPipeline.UtteranceState.TRANSCRIBING -> AudioState.Transcribing
                VadAudioPipeline.UtteranceState.IDLE -> when (_audioState.value) {
                    AudioState.Recording, AudioState.Transcribing -> AudioState.Idle
                    else -> _audioState.value
                }
            }
        }
        rebuildSystemPrompt()
    }

    fun startVrm() {
        if (!vrmActive.value || _vrmUrl.value != null) return
        viewModelScope.launch {
            Log.d(TAG, "Starting VRM load sequence...")
            _vrmLoadingStatus.value = "Scanning assets for VRM data..."
            val url = VrmAssetHelper.ensureVrm(getApplication<Application>(), character.id)
            _vrmLoadingStatus.value = "Mapping humanoid bone structure..."
            _vrmUrl.value = url

            _vrmLoadingStatus.value = "Connecting GLTF extensions..."
            kotlinx.coroutines.delay(300)
            
            _vrmLoadingStatus.value = "Initializing spring-bone physics..."
            val animUrl = VrmAssetHelper.ensureAnim(getApplication(), "idle_1")
                ?: VrmAssetHelper.ensureAnim(getApplication(), "Idle_1")
                ?: VrmAssetHelper.ensureAnim(getApplication(), "idle")
                ?: VrmAssetHelper.ensureAnim(getApplication(), "pose1")
            _idleAnimUrl.value = animUrl

            // Fallback timeout: clear loading overlay after 3.5s if signal was missed
            kotlinx.coroutines.delay(3500)
            if (_vrmLoading.value) {
                Log.w(TAG, "VRM load timeout fallback — triggering onVrmLoaded()")
                onVrmLoaded()
            }
        }
    }

    private fun allModelsReady(): Boolean {
        val whisper = AudioConfig.getWhisperVariant(_selectedWhisperId.value)
        val llmVariant = com.ttt.companion.llm.ModelConfig.getLlmVariant(_selectedLlmId.value)
        val architectVariant = com.ttt.companion.llm.ModelConfig.LLM_VARIANTS.find { it.isSpecialist }
        
        val mainModelsReady = downloader.isModelReady(llmVariant) &&
                audioDl.areFilesReady(whisper.subDir, whisper.files) &&
                audioDl.areFilesReady(AudioConfig.TTS_DIR, AudioConfig.TTS_FILES)
        
        val architectReady = if (_cognitiveMemoryEnabled.value && architectVariant != null) {
            downloader.isModelReady(architectVariant)
        } else true
        
        return mainModelsReady && architectReady
    }

    // Application-scoped supervisor scope for background downloads that survive UI navigation
    private val backgroundDownloadScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, e ->
        Log.e(TAG, "Background download unhandled exception", e)
        _downloadState.value = DownloadState.Failed(e.message ?: "Unknown error")
    })

    private var downloadJob: Job? = null
    private val loadMutex = Mutex()

    // --- Download sequence --------------------------------------------------

    fun startDownload() {
        if (downloadJob?.isActive == true) return
        downloadJob = backgroundDownloadScope.launch {
            val llmVariant = com.ttt.companion.llm.ModelConfig.getLlmVariant(_selectedLlmId.value)
            if (!downloader.isModelReady(llmVariant)) {
                downloader.download(llmVariant) { state -> _downloadState.value = state }
                if (_downloadState.value is DownloadState.Failed) return@launch
            }

            if (_cognitiveMemoryEnabled.value) {
                val architectVariant = com.ttt.companion.llm.ModelConfig.LLM_VARIANTS.find { it.isSpecialist }
                if (architectVariant != null && !downloader.isModelReady(architectVariant)) {
                    downloader.download(architectVariant) { state -> _downloadState.value = state }
                    if (_downloadState.value is DownloadState.Failed) return@launch
                }
            }
            
            val whisper = AudioConfig.getWhisperVariant(_selectedWhisperId.value)
            if (!audioDl.areFilesReady(whisper.subDir, whisper.files)) {
                try {
                    audioDl.downloadAll(whisper.subDir, whisper.files, whisper.displayName) { l, p, r, t ->
                        _downloadState.value = DownloadState.Downloading(SetupPhase.STT, l, p, r, t)
                    }
                } catch (e: Exception) {
                    _downloadState.value = DownloadState.Failed("STT: ${e.message}")
                    return@launch
                }
            }
            if (!audioDl.areFilesReady(AudioConfig.TTS_DIR, AudioConfig.TTS_FILES)) {
                try {
                    audioDl.downloadAll(AudioConfig.TTS_DIR, AudioConfig.TTS_FILES, SetupPhase.TTS.displayName) { l, p, r, t ->
                        _downloadState.value = DownloadState.Downloading(SetupPhase.TTS, l, p, r, t)
                    }
                } catch (e: Exception) {
                    _downloadState.value = DownloadState.Failed("TTS: ${e.message}")
                    return@launch
                }
            }

            // Download VAD & CAM++ Speaker Recognition models
            if (!audioDl.areFilesReady(AudioConfig.VAD_DIR, AudioConfig.VAD_FILES)) {
                try {
                    audioDl.downloadAll(AudioConfig.VAD_DIR, AudioConfig.VAD_FILES, "Silero VAD") { l, p, r, t ->
                        _downloadState.value = DownloadState.Downloading(SetupPhase.STT, l, p, r, t)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "VAD download warning: ${e.message}")
                }
            }
            if (!audioDl.areFilesReady(AudioConfig.SPEAKER_DIR, AudioConfig.SPEAKER_FILES)) {
                try {
                    audioDl.downloadAll(AudioConfig.SPEAKER_DIR, AudioConfig.SPEAKER_FILES, "CAM++ Speaker") { l, p, r, t ->
                        _downloadState.value = DownloadState.Downloading(SetupPhase.STT, l, p, r, t)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Speaker model download warning: ${e.message}")
                }
            }

            copyVoiceSampleIfNeeded()
            _downloadState.value = DownloadState.Done
            loadAllModels()
        }
    }

    suspend fun ensureVoiceModelsReady(): Boolean = withContext(Dispatchers.IO) {
        val vadReady = audioDl.areFilesReady(AudioConfig.VAD_DIR, AudioConfig.VAD_FILES)
        val speakerReady = audioDl.areFilesReady(AudioConfig.SPEAKER_DIR, AudioConfig.SPEAKER_FILES)
        if (vadReady && speakerReady) {
            if (!speakerService.isReady()) speakerService.init()
            vadPipeline.initVad()
            return@withContext true
        }

        try {
            if (!vadReady) {
                audioDl.downloadAll(AudioConfig.VAD_DIR, AudioConfig.VAD_FILES, "Silero VAD") { _, _, _, _ -> }
            }
            if (!speakerReady) {
                audioDl.downloadAll(AudioConfig.SPEAKER_DIR, AudioConfig.SPEAKER_FILES, "CAM++ Speaker") { _, _, _, _ -> }
            }
            speakerService.init()
            vadPipeline.initVad()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download voice recognition models on demand", e)
            false
        }
    }

    // --- Model loading ------------------------------------------------------

    private fun loadAllModels() {
        viewModelScope.launch(Dispatchers.IO) {
            loadMutex.withLock {
                try {
                    vadPipeline.stopPipeline()
                    llm.unloadSafely()
                    sttService.release()
                    ttsService.release()
                    copyVoiceSampleIfNeeded()
                    withContext(Dispatchers.Main) { _modelState.value = LlmService.LoadState.Loading }

                    _llmLoadingStatus.value = "Checking model files..."
                    val llmVariant = com.ttt.companion.llm.ModelConfig.getLlmVariant(_selectedLlmId.value)
                    val modelFile = downloader.getModelFile(llmVariant)
                    if (!modelFile.exists() || modelFile.length() == 0L) {
                        throw IllegalStateException("Selected LLM model is missing")
                    }
                    _llmLoadingStatus.value = "Loading ${llmVariant.displayName} (${modelFile.length() / 1024 / 1024} MB)..."

                    val activeCharacter = character.copy(
                        name = _customName.value,
                        systemPrompt = fullSystemPrompt,
                        presencePenalty = _presencePenalty.value,
                        modelPath = modelFile.absolutePath,
                        skipThinking = !llmVariant.isReasoning
                    )

                    val llmResult = llm.loadModel(activeCharacter, contextSize = _customContextSize.value)
                    withContext(Dispatchers.Main) {
                        _modelState.value = llmResult
                        if (llmResult is LlmService.LoadState.Ready) {
                            _llmLoadingStatus.value = "Model ready"
                        }
                    }
                    if (llmResult is LlmService.LoadState.Error) return@withLock

                    Log.d(TAG, "Initializing STT with model: ${_selectedWhisperId.value}...")
                    val whisper = AudioConfig.getWhisperVariant(_selectedWhisperId.value)
                    val sttResult = sttService.init(whisper)
                    withContext(Dispatchers.Main) { _sttReady.value = sttResult is SttService.LoadState.Ready }

                    if (audioDl.areFilesReady(AudioConfig.SPEAKER_DIR, AudioConfig.SPEAKER_FILES)) speakerService.init()
                    _hasVoiceProfileEnrolled.value = speakerService.hasEnrolledProfile()
                    if (audioDl.areFilesReady(AudioConfig.VAD_DIR, AudioConfig.VAD_FILES)) vadPipeline.initVad()
                    vadPipeline.setOnSpeechRecognizedListener { text ->
                        viewModelScope.launch { sendMessage(text) }
                    }
                    vadPipeline.isHandsFreeEnabled = _continuedConversationEnabled.value
                    if (_continuedConversationEnabled.value && hasMicPermission) vadPipeline.startPipeline()

                    Log.d(TAG, "Initializing TTS with lang: ${_customVoiceLang.value} (blend=${_useBlending.value})...")
                    val blendRecipe = if (_useBlending.value) {
                        TtsService.VoiceRecipe(
                            weights = mapOf(
                                _voiceA.value to _blendRatio.value,
                                _voiceB.value to (1.0f - _blendRatio.value)
                            )
                        )
                    } else null
                    val ttsResult = ttsService.init(
                        character.voiceSamplePath,
                        lang = _customVoiceLang.value,
                        recipe = blendRecipe
                    )
                    withContext(Dispatchers.Main) { _ttsReady.value = ttsResult is TtsService.LoadState.Ready }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Model initialization failed", e)
                    withContext(Dispatchers.Main) {
                        _modelState.value = LlmService.LoadState.Error(e.message ?: "Model initialization failed")
                        _llmLoadingStatus.value = "Load failed"
                    }
                }
            }
        }
    }

    private fun copyVoiceSampleIfNeeded() {
        val assetPath = AudioConfig.VOICE_SAMPLE_ASSET
        val dest = File(character.voiceSamplePath)
        if (dest.exists() && dest.length() > 0L) return
        Log.i(TAG, "Copying voice sample from APK...")
        dest.parentFile?.mkdirs()
        try {
            getApplication<Application>().assets
                .open(assetPath)
                .use { i -> dest.outputStream().use { i.copyTo(it) } }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to refresh voice sample: ${e.message}")
        }
    }

    // --- Chat ---------------------------------------------------------------

    fun sendMessage(userText: String) {
        if ((userText.isBlank() && _selectedImagePath.value == null) || _isLoading.value || _isSpeaking.value) return

        vadPipeline.beginConversationTurn()
        val currentImage = _selectedImagePath.value
        _selectedImagePath.value = null // Clear for next message

        val userMsg = ChatMessage(
            role = "user", 
            content = userText.trim(),
            hasImage = currentImage != null
        )
        val updatedHistory = _messages.value
            .filterNot { it.isError }
            .plus(userMsg)
        _messages.value = updatedHistory
        _isLoading.value = true

        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            try {
                if (_parallelTtsEnabled.value) {
                    ttsService.clearQueue()
                }

                val chatResult = llm.chat(
                    history = updatedHistory, 
                    systemPrompt = fullSystemPrompt, 
                    characterId = character.id,
                    userName = _userName.value,
                    forceCpu = false,
                    forceReasoning = _reasoningEnabled.value,
                    reasoningThreshold = _reasoningThreshold.value,
                    nudgeType = _nudgeType.value,
                    useOfficialNudge = _useOfficialNudge.value,
                    onSentenceComplete = if (_parallelTtsEnabled.value && _ttsReady.value) {
                        { sentence ->
                            val exprMatch = EXPR_REGEX.find(sentence)
                            exprMatch?.let {
                                triggerExpression(it.groupValues[1])
                            }
                            val cleanedMarkup = TOOL_CALL_REGEX.replace(sentence, "")
                            if (cleanedMarkup.isNotBlank()) {
                                val clean = cleanForTts(cleanedMarkup)
                                if (clean.length > 2) {
                                    ttsService.enqueue(
                                        text = clean,
                                        voiceId = if (_useBlending.value) 0 else _customVoiceId.value,
                                        speed = _ttsSpeed.value,
                                        pitch = _ttsPitch.value,
                                        formant = _ttsFormant.value
                                    )
                                }
                            }
                        }
                    } else null,
                    imagePath = currentImage,
                    maxImageDim = _visionResolution.value
                )
                val rawResponse = chatResult.text
                val parseResult = com.ttt.companion.tools.ToolCallParser.parse(rawResponse)
                parseResult.toolCall?.let { toolCall ->
                    try {
                        toolRouter.execute(toolCall)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to execute tool call", e)
                    }
                }

                // If sequential TTS or TTS disabled, extract expression from the full response:
                val allExpressions = EXPR_REGEX
                    .findAll(parseResult.cleanedResponse)
                    .map { it.groupValues[1] }
                    .toList()
                if (!_parallelTtsEnabled.value && allExpressions.isNotEmpty()) {
                    triggerExpression(allExpressions.first())
                }

                val response = parseResult.cleanedResponse
                    .replace(EXPR_REGEX, "")
                    .trim()
                val assistantMsg = ChatMessage(
                    role = "assistant", 
                    content = response,
                    performanceStats = chatResult.stats
                )
                _messages.value = updatedHistory + assistantMsg
                _isLoading.value = false

                if (_ttsReady.value) {
                    _audioState.value = AudioState.Speaking
                    _isSpeaking.value = true
                    vadPipeline.notifyTtsState(true)
                    try {
                        if (_parallelTtsEnabled.value) {
                            ttsService.playQueue(
                                pitch = _ttsPitch.value,
                                expectedSentences = chatResult.sentenceCount
                            )
                        } else {
                            val cleanResponse = cleanForTts(response)
                            val activeVoiceId = if (_useBlending.value) 0 else _customVoiceId.value
                            ttsService.speak(
                                text = cleanResponse, 
                                voiceId = activeVoiceId,
                                speed = _ttsSpeed.value,
                                pitch = _ttsPitch.value,
                                formant = _ttsFormant.value
                            )
                        }
                    } finally {
                        vadPipeline.notifyTtsState(false)
                        _isSpeaking.value = false
                        _audioState.value = AudioState.Idle
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.update { history ->
                    history + ChatMessage(role = "assistant", content = "[Error: ${e.message}]", isError = true)
                }
            } finally {
                _isLoading.value = false
                vadPipeline.finishConversationTurn()
            }
        }
    }

    fun previewVoice(voiceId: Int, lang: String) {
        if (!_ttsReady.value) return
        viewModelScope.launch {
            _audioState.value = AudioState.Speaking
            _isSpeaking.value = true
            vadPipeline.notifyTtsState(true)
            try {
                val phrase = when(lang) {
                    "ja" -> "こんにちは、私の新しい声はどうですか？"
                    "zh" -> "你好，你觉得我的新声音怎么样？"
                    else -> "Hello, how does my new voice sound to you?"
                }
                
                // If blending is ON, always preview the blend (Slot 0) 
                // regardless of which list item was clicked.
                val activeVoiceId = if (_useBlending.value) 0 else voiceId
                
                ttsService.speak(phrase, voiceId = activeVoiceId, speed = _ttsSpeed.value, pitch = _ttsPitch.value, formant = _ttsFormant.value)
            } finally {
                vadPipeline.notifyTtsState(false)
                _isSpeaking.value = false
                _audioState.value = AudioState.Idle
            }
        }
    }

    fun previewCurrentTts() {
        if (!_ttsReady.value) return
        viewModelScope.launch {
            _audioState.value = AudioState.Speaking
            _isSpeaking.value = true
            vadPipeline.notifyTtsState(true)
            try {
                val phrase = "Checking in. How do I sound with these settings?"
                val activeVoiceId = if (_useBlending.value) 0 else _customVoiceId.value
                ttsService.speak(
                    phrase, 
                    voiceId = activeVoiceId, 
                    speed = _ttsSpeed.value, 
                    pitch = _ttsPitch.value, 
                    formant = _ttsFormant.value
                )
            } finally {
                vadPipeline.notifyTtsState(false)
                _isSpeaking.value = false
                _audioState.value = AudioState.Idle
            }
        }
    }

    fun setTtsSpeed(value: Float) {
        _ttsSpeed.value = value
        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .edit().putFloat("char_tts_speed", value).apply()
    }

    fun setTtsPitch(value: Float) {
        _ttsPitch.value = value
        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .edit().putFloat("char_tts_pitch", value).apply()
    }

    fun setTtsFormant(value: Float) {
        _ttsFormant.value = value
        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .edit().putFloat("char_tts_formant", value).apply()
    }

    fun setBlendRatio(value: Float) {
        _blendRatio.value = value
        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .edit().putFloat("blend_ratio", value).apply()
        if (_useBlending.value) {
            viewModelScope.launch(Dispatchers.IO) {
                val recipe = TtsService.VoiceRecipe(
                    weights = mapOf(
                        _voiceA.value to value,
                        _voiceB.value to (1.0f - value)
                    )
                )
                val result = ttsService.init(character.voiceSamplePath, lang = _customVoiceLang.value, recipe = recipe)
                withContext(Dispatchers.Main) {
                    _ttsReady.value = result is TtsService.LoadState.Ready
                }
            }
        }
    }

    // --- Voice input --------------------------------------------------------

    fun startRecording() {
        if (_audioState.value is AudioState.Recording || _audioState.value is AudioState.Transcribing) return
        voiceRecorder.stopFlag = false
        _audioState.value = AudioState.Recording
        viewModelScope.launch {
            try {
                vadPipeline.stopPipeline()
                val wavFile = voiceRecorder.startRecording()
                if (wavFile == null) {
                    _audioState.value = AudioState.Error("Mic permission required")
                    return@launch
                }
                _audioState.value = AudioState.Transcribing
                val (samples, sr) = withContext(Dispatchers.IO) { voiceRecorder.readWavAsFloat(wavFile) }
                val text = withContext(Dispatchers.IO) { sttService.transcribe(samples, sr) }
                _audioState.value = AudioState.Idle
                if (text.isNotBlank()) sendMessage(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Recording/transcription failed", e)
                _audioState.value = AudioState.Error(e.message ?: "Recording failed")
            } finally {
                voiceRecorder.stopFlag = false
                if (_continuedConversationEnabled.value && _modelState.value is LlmService.LoadState.Ready && hasMicPermission) {
                    vadPipeline.startPipeline()
                }
            }
        }
    }

    fun stopRecording() { voiceRecorder.stopFlag = true }

    fun stopAll() {
        Log.i(TAG, "Full stop requested (LLM + TTS + MIC)")
        chatJob?.cancel()
        chatJob = null
        
        llm.stop()
        ttsService.stop()
        stopRecording()
        
        _isLoading.value = false
        _isSpeaking.value = false
        _audioState.value = AudioState.Idle
    }

    fun toggleMic() {
        if (_isLoading.value || _isSpeaking.value || _audioState.value == AudioState.Recording) {
            stopAll()
        } else {
            startRecording()
        }
    }

    // --- Continued Conversation & Speaker Recognition -----------------------

    fun setContinuedConversationEnabled(enabled: Boolean) {
        if (enabled && (_modelState.value !is LlmService.LoadState.Ready || !hasMicPermission)) {
            _continuedConversationEnabled.value = false
            getApplication<Application>().getSharedPreferences("voice_prefs", Application.MODE_PRIVATE)
                .edit().putBoolean("continued_conv", false).apply()
            vadPipeline.stopPipeline()
            return
        }
        _continuedConversationEnabled.value = enabled
        getApplication<Application>().getSharedPreferences("voice_prefs", Application.MODE_PRIVATE)
            .edit().putBoolean("continued_conv", enabled).apply()

        vadPipeline.isHandsFreeEnabled = enabled
        if (enabled) {
            vadPipeline.startPipeline()
        } else {
            vadPipeline.stopPipeline()
            if (_audioState.value is AudioState.Recording || _audioState.value is AudioState.Transcribing) {
                _audioState.value = AudioState.Idle
            }
        }
    }

    fun startVoiceEnrollmentRecording(onSampleCaptured: (FloatArray) -> Unit) {
        voiceRecorder.stopFlag = false
        viewModelScope.launch {
            vadPipeline.stopPipeline()
            val wavFile = voiceRecorder.startRecording()
            if (_continuedConversationEnabled.value) {
                vadPipeline.startPipeline()
            }
            if (wavFile == null) return@launch
            val (samples, _) = withContext(Dispatchers.IO) { voiceRecorder.readWavAsFloat(wavFile) }
            onSampleCaptured(samples)
        }
    }

    fun stopVoiceEnrollmentRecording() {
        voiceRecorder.stopFlag = true
    }

    suspend fun extractSpeakerEmbedding(samples: FloatArray): FloatArray? {
        return speakerService.extract(samples)
    }

    suspend fun processVoiceEnrollment(embeddings: List<FloatArray>): SpeakerRecognitionService.EnrollmentQualityResult {
        val result = speakerService.processEnrollment(embeddings)
        if (result.isValid) {
            _hasVoiceProfileEnrolled.value = true
        }
        return result
    }

    // --- VRM / Lip sync -----------------------------------------------------

    fun setAppMode(mode: AppMode) {
        _appMode.value = mode
        if (mode == AppMode.MODE_2D) {
            skipVrm()
        } else if (mode == AppMode.MODE_3D) {
            _vrmActive.value = true
            _vrmLoading.value = true
            startVrm()
        }
    }

    fun setLegacyTestScreen(enabled: Boolean) {
        _useLegacyTestScreen.value = enabled
        getApplication<Application>().getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("use_legacy_test", enabled)
            .apply()
    }

    fun enterDownloadMode() {
        _downloadState.value = DownloadState.Idle
    }

    private var vrmLoadedOnce = false

    fun skipVrm() {
        if (vrmLoadedOnce) return
        Log.i(TAG, "Skipping VRM loading, starting LLM immediately")
        vrmLoadedOnce = true
        _vrmActive.value = false
        _vrmUrl.value = null
        _vrmLoading.value = false
        if (allModelsReady()) {
            loadAllModels()
        }
    }

    fun onVrmLoaded() {
        if (vrmLoadedOnce) return
        vrmLoadedOnce = true
        _vrmLoading.value = false
        Log.i(TAG, "VRM loaded successfully")
        viewModelScope.launch {
            kotlinx.coroutines.delay(2000)
            if (allModelsReady()) {
                loadAllModels()
            }
        }
    }
    fun onVrmError(msg: String) {
        Log.e(TAG, "VRM error: $msg")
        skipVrm()
    }

    // --- Navigation ---------------------------------------------------------

    fun setScreen(screen: Screen) {
        _currentScreen.value = screen
    }

    // --- Character Settings -------------------------------------------------

    private fun getPromptBody(fullPrompt: String): String {
        val lines = fullPrompt.trimIndent().lines()
        return if (lines.isNotEmpty() && lines[0].contains("You are", ignoreCase = true)) {
            lines.drop(1).joinToString("\n").trimIndent()
        } else {
            fullPrompt
        }
    }

    private fun buildFullPrompt(name: String, body: String): String {
        val mandatoryLine = "You are $name, a local AI running on the user's mobile phone."
        return mandatoryLine + "\n" + body
    }

    private fun rebuildSystemPrompt() {
        viewModelScope.launch {
            val mem = if (_longTermMemoryEnabled.value) memoryManager.buildMemoryBlock(character.id) else ""
            fullSystemPrompt = buildFullPrompt(_customName.value, _customPrompt.value) +
                if (mem.isNotBlank()) "\n\n$mem" else ""
        }
    }

    fun saveCharacterSettings(
        name: String, 
        promptBody: String, 
        voiceId: Int, 
        voiceLang: String, 
        speed: Float, 
        pitch: Float,
        formant: Float,
        useBlend: Boolean = false,
        vA: Int = 0,
        vB: Int = 0,
        ratio: Float = 0.5f
    ) {
        val promptOrIdentityChanged =
            name != _customName.value || promptBody != _customPrompt.value
        val voiceRuntimeChanged =
            voiceLang != _customVoiceLang.value ||
            useBlend != _useBlending.value ||
            (useBlend && (vA != _voiceA.value || vB != _voiceB.value))

        _customName.value = name
        _customPrompt.value = promptBody
        _customVoiceId.value = voiceId
        _customVoiceLang.value = voiceLang
        _ttsSpeed.value = speed
        _ttsPitch.value = pitch
        _ttsFormant.value = formant
        
        _useBlending.value = useBlend
        _voiceA.value = vA
        _voiceB.value = vB
        _blendRatio.value = ratio
        
        rebuildSystemPrompt()

        getApplication<Application>().getSharedPreferences("character_prefs", Application.MODE_PRIVATE)
            .edit()
            .putString("char_name", name)
            .putString("char_prompt", promptBody)
            .putInt("char_voice_id", voiceId)
            .putString("char_voice_lang", voiceLang)
            .putFloat("char_tts_speed", speed)
            .putFloat("char_tts_pitch", pitch)
            .putFloat("char_tts_formant", formant)
            .putBoolean("use_blending", useBlend)
            .putInt("blend_voice_a", vA)
            .putInt("blend_voice_b", vB)
            .putFloat("blend_ratio", ratio)
            .apply()

        if (promptOrIdentityChanged) {
            restartLlm()
        } else if (voiceRuntimeChanged) {
            viewModelScope.launch(Dispatchers.IO) {
                val recipe = if (useBlend) {
                    TtsService.VoiceRecipe(
                        weights = mapOf(vA to ratio, vB to (1.0f - ratio))
                    )
                } else null
                val result = ttsService.init(
                    character.voiceSamplePath,
                    lang = voiceLang,
                    recipe = recipe
                )
                withContext(Dispatchers.Main) {
                    _ttsReady.value = result is TtsService.LoadState.Ready
                }
            }
        }
    }

    fun resetCharacterSettings() {
        val defaultChar = defaultCharacter(getApplication<Application>().filesDir)
        val defaultBody = getPromptBody(defaultChar.systemPrompt)
        
        saveCharacterSettings(defaultChar.name, defaultBody, defaultChar.ttsVoiceId, defaultChar.ttsLang, 1.1f, 1.0f, 1.0f)
    }

    // --- Service Management -------------------------------------------------

    fun restartLlm() {
        viewModelScope.launch(Dispatchers.IO) {
            Log.i(TAG, "Restarting LLM services...")
            stopAll()
            withContext(Dispatchers.Main) {
                _modelState.value = LlmService.LoadState.Idle
                _sttReady.value = false
                _ttsReady.value = false
            }
            loadAllModels()
        }
    }

    fun restartVrmEngine() {
        Log.i(TAG, "Restarting 3D engine...")
        _vrmUrl.value = null
        _idleAnimUrl.value = null
        _vrmLoading.value = true
        _vrmLoadingStatus.value = "Unloading previous avatar..."
        vrmLoadedOnce = false
        viewModelScope.launch {
            kotlinx.coroutines.delay(200)
            startVrm()
        }
    }

    fun importCustomVrm(uriString: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val uri = android.net.Uri.parse(uriString)
                val context = getApplication<Application>()
                val targetFile = File(context.filesDir, "characters/aria/model.vrm")
                targetFile.parentFile?.mkdirs()
                val tempFile = File.createTempFile("import_", ".vrm", context.cacheDir)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalArgumentException("Could not open selected VRM")
                if (tempFile.length() < 100) throw IllegalArgumentException("Selected VRM file is empty or invalid")
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
                Log.i(TAG, "Custom VRM imported successfully to ${targetFile.absolutePath}")
                withContext(Dispatchers.Main) {
                    restartVrmEngine()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to import custom VRM", e)
            }
        }
    }

    fun saveLlmSettings(contextSize: Int) {
        _customContextSize.value = contextSize
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putInt("llm_context_size", contextSize)
            .apply()
        
        restartLlm()
    }

    fun saveUserName(name: String) {
        _userName.value = name
        getApplication<Application>().getSharedPreferences("user_prefs", Application.MODE_PRIVATE)
            .edit()
            .putString("user_name", name)
            .apply()
    }

    fun loadMemories() {
        viewModelScope.launch {
            _memories.value = memoryManager.getAll(character.id)
        }
    }

    fun deleteMemory(entry: com.ttt.companion.memory.MemoryEntry) {
        viewModelScope.launch {
            memoryManager.deleteMemory(entry)
            loadMemories() // Refresh list
        }
    }

    fun addManualMemory(summary: String) {
        viewModelScope.launch {
            memoryManager.saveManual(character.id, summary, llm)
            loadMemories() // Refresh list
        }
    }

    fun setShowPerformanceStats(enabled: Boolean) {
        _showPerformanceStats.value = enabled
        getApplication<Application>().getSharedPreferences("debug_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("show_perf_stats", enabled)
            .apply()
    }

    fun setPresencePenalty(value: Float) {
        _presencePenalty.value = value
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putFloat("presence_penalty", value)
            .apply()
    }

    fun selectLlmModel(id: String) {
        if (_selectedLlmId.value == id) return
        
        _selectedLlmId.value = id
        _isMultimodal.value = com.ttt.companion.llm.ModelConfig.getLlmVariant(id).isMultimodal

        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putString("llm_model_id", id)
            .apply()
            
        // If the new model isn't downloaded, go to setup
        if (!allModelsReady()) {
            _downloadState.value = DownloadState.Idle
        } else {
            restartLlm()
        }
    }

    fun setReasoningEnabled(enabled: Boolean) {
        _reasoningEnabled.value = enabled
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("reasoning_enabled", enabled)
            .apply()
    }

    fun setReasoningThreshold(value: Int) {
        _reasoningThreshold.value = value
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putInt("reasoning_threshold", value)
            .apply()
    }

    fun setUseOfficialNudge(enabled: Boolean) {
        _useOfficialNudge.value = enabled
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("use_official_nudge", enabled)
            .apply()
    }

    fun setCognitiveMemoryEnabled(enabled: Boolean) {
        _cognitiveMemoryEnabled.value = enabled
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("cognitive_memory_enabled", enabled)
            .apply()
            
        // If enabling, ensure models are ready
        if (enabled && !allModelsReady()) {
            _downloadState.value = DownloadState.Idle
        }
    }

    fun setLongTermMemoryEnabled(enabled: Boolean) {
        _longTermMemoryEnabled.value = enabled
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("long_term_memory_enabled", enabled)
            .apply()
        
        rebuildSystemPrompt()
    }

    fun setParallelTtsEnabled(enabled: Boolean) {
        _parallelTtsEnabled.value = enabled
        getApplication<Application>().getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("parallel_tts", enabled)
            .apply()
    }

    fun setUseSystemPromptCache(enabled: Boolean) {
        _useSystemPromptCache.value = enabled
        getApplication<Application>().getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("use_system_prompt_cache", enabled)
            .apply()
    }

    fun setVisionResolution(value: Int) {
        _visionResolution.value = value
        getApplication<Application>().getSharedPreferences("experimental_prefs", Application.MODE_PRIVATE)
            .edit()
            .putInt("vision_resolution", value)
            .apply()
    }

    fun setNudgeType(type: LlmService.NudgeType) {
        _nudgeType.value = type
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putString("nudge_type", type.name)
            .apply()
    }

    fun selectWhisperModel(modelId: String) {
        val oldId = _selectedWhisperId.value
        if (oldId == modelId) return

        _selectedWhisperId.value = modelId
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putString("whisper_model_id", modelId)
            .apply()

        if (!_keepOldModels.value) {
            val oldVariant = AudioConfig.getWhisperVariant(oldId)
            viewModelScope.launch(Dispatchers.IO) {
                sttService.release()
                audioDl.deleteModelDir(oldVariant.subDir)
            }
        }
        
        // Return to setup/download if not ready
        if (!allModelsReady()) {
            _downloadState.value = DownloadState.Idle
        } else {
            restartLlm()
        }
    }

    fun setKeepOldModels(enabled: Boolean) {
        _keepOldModels.value = enabled
        getApplication<Application>().getSharedPreferences("llm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("keep_old_models", enabled)
            .apply()
    }

    fun setSelectedImage(path: String?) {
        _selectedImagePath.value = path
    }

    // --- Camera Management --------------------------------------------------

    fun toggleCameraLock() {
        val newState = !_isCameraLocked.value
        _isCameraLocked.value = newState
        getApplication<Application>().getSharedPreferences("vrm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putBoolean("cam_locked", newState)
            .apply()
    }

    fun saveCameraPosition(rx: Float, ry: Float, zoom: Float) {
        getApplication<Application>().getSharedPreferences("vrm_prefs", Application.MODE_PRIVATE)
            .edit()
            .putFloat("cam_rx", rx)
            .putFloat("cam_ry", ry)
            .putFloat("cam_zoom", zoom)
            .apply()
        Log.d(TAG, "Camera position saved: R($rx,$ry) Z($zoom)")
    }

    fun loadCameraPosition(): FloatArray? {
        val prefs = getApplication<Application>().getSharedPreferences("vrm_prefs", Application.MODE_PRIVATE)
        if (!prefs.contains("cam_rx")) return null
        return floatArrayOf(
            prefs.getFloat("cam_rx", 0f), 
            prefs.getFloat("cam_ry", 0f), 
            prefs.getFloat("cam_zoom", 1.3f)
        )
    }



    fun endSession() {
        viewModelScope.launch {
            try {
                if (_longTermMemoryEnabled.value) {
                    memoryManager.summarizeAndSave(character.id, _messages.value, llm)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error summarizing session", e)
            } finally {
                stopAll()
                llm.unload()
                sttService.release()
                ttsService.release()
            }
        }
    }

    override fun onCleared() {
        stopAll()
        vadPipeline.stopPipeline()
        vadPipeline.release()
        llm.unload()
        sttService.release()
        ttsService.release()
        backgroundDownloadScope.cancel()
        super.onCleared()
    }
}
