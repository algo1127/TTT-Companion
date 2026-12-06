package com.ttt.companion.llm

import android.content.Context
import android.util.Log
import com.ttt.companion.model.CharacterProfile
import com.ttt.companion.model.ChatMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class LlmService(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var engine: LlmEngine
    private val vectorMemory = com.ttt.companion.memory.VectorMemoryManager(context)
    private val nativeMutex = Mutex()

    val engineName: String get() = engine.engineName
    val computeUnit: String get() = engine.computeUnit

    private var lastProfile: CharacterProfile? = null
    private var lastContextSize: Int = 2048

    init {
        engine = getEngine(forceCpu = false)
    }

    private fun getEngine(forceCpu: Boolean): LlmEngine {
        val isSnapdragon = DeviceUtils.isSnapdragonDevice()
        val isGenieXAvailable = DeviceUtils.isGenieXAvailable()

        return if (isSnapdragon && isGenieXAvailable && !forceCpu) {
            Log.i("LlmService", "Initializing Snapdragon GenieX Engine")
            GenieXEngine(context)
        } else {
            Log.i("LlmService", "Initializing Standard Llama.cpp Engine (Forced CPU: $forceCpu)")
            LlamaCppEngine(context.contentResolver, ModelDownloader(context))
        }
    }

    sealed class LoadState {
        data object Idle    : LoadState()
        data object Loading : LoadState()
        data object Ready   : LoadState()
        data class Error(val message: String) : LoadState()
    }

    suspend fun loadModel(profile: CharacterProfile, contextSize: Int = 2048): LoadState {
        return nativeMutex.withLock {
            Log.d("LlmService", "Loading model via engine: ${engine::class.simpleName}")
            lastProfile = profile
            lastContextSize = contextSize
            engine.loadModel(profile, contextSize)
        }
    }

    fun unload() {
        engine.unload()
        // We keep lastProfile so we can reload it after the Architect finishes
    }

    suspend fun unloadSafely() {
        nativeMutex.withLock {
            engine.unload()
        }
    }

    suspend fun reloadLastModel(): LoadState {
        return nativeMutex.withLock {
            val profile = lastProfile ?: return@withLock LoadState.Idle
            Log.i("LlmService", "Reloading last model: ${profile.name}")
            engine.loadModel(profile, lastContextSize)
        }
    }

    fun stop() {
        scope.launch {
            engine.stop()
        }
    }

    data class ChatResult(
        val text: String,
        val stats: com.ttt.companion.model.PerformanceStats? = null,
        val sentenceCount: Int = 0
    )

    enum class NudgeType { NO_THINK, DONE }

    suspend fun chat(
        history: List<ChatMessage>,
        systemPrompt: String,
        characterId: String,
        userName: String = "User",
        forceCpu: Boolean = false,
        forceReasoning: Boolean = false,
        reasoningThreshold: Int = 150,
        nudgeType: NudgeType = NudgeType.NO_THINK,
        useOfficialNudge: Boolean = false,
        onSentenceComplete: (suspend (String) -> Unit)? = null,
        imagePath: String? = null,
        maxImageDim: Int = 512
    ): ChatResult = nativeMutex.withLock {
        chatLocked(
            history = history,
            systemPrompt = systemPrompt,
            characterId = characterId,
            userName = userName,
            forceCpu = forceCpu,
            forceReasoning = forceReasoning,
            reasoningThreshold = reasoningThreshold,
            nudgeType = nudgeType,
            useOfficialNudge = useOfficialNudge,
            onSentenceComplete = onSentenceComplete,
            imagePath = imagePath,
            maxImageDim = maxImageDim
        )
    }

    private suspend fun chatLocked(
        history: List<ChatMessage>,
        systemPrompt: String,
        characterId: String,
        userName: String,
        forceCpu: Boolean,
        forceReasoning: Boolean,
        reasoningThreshold: Int,
        nudgeType: NudgeType,
        useOfficialNudge: Boolean,
        onSentenceComplete: (suspend (String) -> Unit)?,
        imagePath: String?,
        maxImageDim: Int
    ): ChatResult {
        // Long-Term Memory Retrieval
        val memoryEnabled = context.getSharedPreferences("llm_prefs", Context.MODE_PRIVATE)
            .getBoolean("long_term_memory_enabled", false)
        
        val relevantMemory = if (memoryEnabled) {
            vectorMemory.findRelevant(characterId, history.lastOrNull { it.role == "user" }?.content ?: "")
        } else ""

        // Engine Swapping Logic
        val currentIsCpu = engine is LlamaCppEngine
        // FORCE CPU for Vision: GenieX SDK doesn't natively expose mmproj yet,
        // so we fall back to Llama.cpp (CPU) if the current turn OR history has an image.
        val hasImageInHistory = history.any { it.hasImage }
        val shouldForceCpu = forceCpu || imagePath != null || hasImageInHistory

        if (shouldForceCpu && !currentIsCpu) {
            Log.i("LlmService", "Swapping to CPU engine for multimodal/background task...")
            engine.unload()
            engine = getEngine(forceCpu = true)
            lastProfile?.let { engine.loadModel(it, lastContextSize) }
        } else if (!shouldForceCpu && currentIsCpu && DeviceUtils.isSnapdragonDevice() && DeviceUtils.isGenieXAvailable()) {
            Log.i("LlmService", "Swapping back to GPU engine for active chat...")
            engine.unload()
            engine = getEngine(forceCpu = false)
            lastProfile?.let { engine.loadModel(it, lastContextSize) }
        }

        // Dynamic Tool Injection
        val lastUserMessage = history.lastOrNull { it.role == "user" }?.content ?: ""
        val detectedTools = com.ttt.companion.tools.IntentClassifier.classify(lastUserMessage)
        val dynamicTools = com.ttt.companion.tools.ToolDefinitions.getDynamicPrompt(detectedTools)
        
        // Vector Memory Retrieval
        // Note: Already retrieved at the start of chat() and stored in relevantMemory
        
        val template = lastProfile?.let { ModelConfig.getVariantForPath(it.modelPath) }?.chatTemplate ?: ModelConfig.ChatTemplate.CHAT_ML

        val prompt = buildString {
            if (template == ModelConfig.ChatTemplate.MINISTRAL) {
                // Ministral / Mistral [INST] format
                append("<s>[INST] ")

                append("CORE IDENTITY:\n")
                append("- Your name is Aria.\n")
                append("- You are a local AI running on the user's mobile phone.\n")
                append("- The person you are talking to is named $userName.\n\n")

                append("PERSONALITY INSTRUCTIONS:\n")
                append(systemPrompt.trim())
                append("\n\n")

                if (relevantMemory.isNotEmpty()) {
                    append("### PERSISTENT MEMORY (Facts about $userName):\n")
                    append(relevantMemory.trim())
                    append("\n\n")
                }

                if (dynamicTools.isNotEmpty()) {
                    append("### AVAILABLE TOOLS:\n")
                    append(dynamicTools.trim())
                    append("\n\n")
                }

                append("STRICT BEHAVIOR RULES:\n")
                append("- Stay in character as Aria: cynical, easily annoyed, and brief.\n")
                append("- Analyze everything (including images) through your sarcastic persona.\n")
                append("- You control your 3D avatar's facial microexpressions using inline tags: [expr:smug], [expr:annoyed], [expr:thinking], [expr:surprised], [expr:happy], [expr:sad], [expr:wink], [expr:blush], [expr:pout], [expr:relaxed]. Use at most 1-2 per response when fitting your tone.\n\n")

                val historySubset = history.takeLast(10)
                historySubset.forEachIndexed { index, msg ->
                    val isUser = msg.role == "user"
                    val cleanedContent = msg.content
                        .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
                        .trim()

                    if (isUser) {
                        if (index > 0) {
                            append("<s>[INST] ")
                        }
                        if (index == historySubset.size - 1 && imagePath != null) {
                            append("[User provided an image] ")
                        } else if (msg.hasImage) {
                            append("[User provided an image] ")
                        }
                        append(cleanedContent)
                        append(" [/INST]")
                    } else {
                        append(" ")
                        append(cleanedContent)
                        append("</s>")
                    }
                }
            } else if (template == ModelConfig.ChatTemplate.LLAMA_3) {
                // Llama-3-Instruct Format
                append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n")

                append("CORE IDENTITY:\n")
                append("- Your name is Aria.\n")
                append("- You are a local AI running on the user's mobile phone.\n")
                append("- The person you are talking to is named $userName.\n\n")

                append("PERSONALITY INSTRUCTIONS:\n")
                append(systemPrompt.trim())
                append("\n\n")

                if (relevantMemory.isNotEmpty()) {
                    append("### PERSISTENT MEMORY (Facts about $userName):\n")
                    append(relevantMemory.trim())
                    append("\n\n")
                }

                if (dynamicTools.isNotEmpty()) {
                    append("### AVAILABLE TOOLS:\n")
                    append(dynamicTools.trim())
                    append("\n\n")
                }

                append("STRICT BEHAVIOR RULES:\n")
                append("- Stay in character as Aria: cynical, easily annoyed, and brief.\n")
                append("- Analyze everything (including images) through your sarcastic persona.\n")
                append("- You control your 3D avatar's facial microexpressions using inline tags: [expr:smug], [expr:annoyed], [expr:thinking], [expr:surprised], [expr:happy], [expr:sad], [expr:wink], [expr:blush], [expr:pout], [expr:relaxed]. Use at most 1-2 per response when fitting your tone.\n")

                append("<|eot_id|>")

                val historySubset = history.takeLast(10)
                historySubset.forEachIndexed { index, msg ->
                    val role = if (msg.role == "user") "user" else "assistant"
                    var cleanedContent = msg.content
                        .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
                        .trim()

                    append("<|start_header_id|>$role<|end_header_id|>\n\n")

                    if (index == historySubset.size - 1 && imagePath != null) {
                        append("[User provided an image]\n")
                    } else if (msg.hasImage) {
                        append("[User provided an image]\n")
                    }

                    append(cleanedContent)
                    append("<|eot_id|>")
                }

                append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            } else {
                // ChatML Format (Qwen default)
                append("<|im_start|>system\n")

                append("CORE IDENTITY:\n")
                append("- Your name is Aria.\n")
                append("- You are a local AI running on the user's mobile phone.\n")
                append("- The person you are talking to is named $userName.\n\n")

                append("PERSONALITY INSTRUCTIONS:\n")
                append(systemPrompt.trim())
                append("\n\n")

                if (relevantMemory.isNotEmpty()) {
                    append("### PERSISTENT MEMORY (Facts about $userName):\n")
                    append(relevantMemory.trim())
                    append("\n\n")
                }

                if (dynamicTools.isNotEmpty()) {
                    append("### AVAILABLE TOOLS:\n")
                    append(dynamicTools.trim())
                    append("\n\n")
                }

                append("STRICT BEHAVIOR RULES:\n")
                append("- Stay in character as Aria: cynical, easily annoyed, and brief.\n")
                append("- Analyze everything (including images) through your sarcastic persona.\n")
                append("- You control your 3D avatar's facial microexpressions using inline tags: [expr:smug], [expr:annoyed], [expr:thinking], [expr:surprised], [expr:happy], [expr:sad], [expr:wink], [expr:blush], [expr:pout], [expr:relaxed]. Use at most 1-2 per response when fitting your tone.\n")

                append("<|im_end|>\n")

                val historySubset = history.takeLast(10)
                historySubset.forEachIndexed { index, msg ->
                    val role = if (msg.role == "user") "user" else "assistant"
                    var cleanedContent = msg.content
                        .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
                        .trim()

                    if (useOfficialNudge && index == historySubset.size - 1 && msg.role == "user") {
                        cleanedContent += if (forceReasoning) " /think" else " /no_think"
                    }

                    append("<|im_start|>$role\n")

                    if (index == historySubset.size - 1 && imagePath != null) {
                        append("<|vision_start|><|image_pad|><|vision_end|>\n")
                    } else if (msg.hasImage) {
                        append("[User provided an image]\n")
                    }

                    append(cleanedContent)
                    append("\n<|im_end|>\n")
                }

                append("<|im_start|>assistant\n")

                if (forceReasoning) {
                    append("<think>")
                } else if (lastProfile?.skipThinking != true && !useOfficialNudge) {
                    val isOmni = lastProfile?.id?.contains("omni") == true
                    if (!isOmni) {
                        val nudge = if (nudgeType == NudgeType.NO_THINK) "/no_think" else "Done."
                        append("<think>\n$nudge</think>\n")
                    }
                }
            }
        }
        
        Log.d("LlmService", "Prompt (Tools: ${detectedTools.joinToString()}): $prompt")

        val result = StringBuilder()
        var currentThinkingState = false
        if (forceReasoning) {
            result.append("<think>")
            currentThinkingState = true
        } else if (lastProfile?.skipThinking != true && !useOfficialNudge) {
            val nudge = if (nudgeType == NudgeType.NO_THINK) "/no_think" else "Done."
            result.append("<think>\n$nudge</think>\n")
            currentThinkingState = false
        }
        
        val finishedDeferred = CompletableDeferred<ChatResult>()

        val chatJob = scope.launch {
            var tokenCount = 0
            var inThinkingBlock = currentThinkingState
            var watchdogTriggered = false
            var currentSentence = StringBuilder()
            var totalSentences = 0

            engine.events.collect { event ->
                when (event) {
                    is LlmEngine.Event.Ongoing -> {
                        tokenCount++
                        result.append(event.word)
                        currentSentence.append(event.word)
                        
                        // Check for sentence completion (Pipelining)
                        if (onSentenceComplete != null && !inThinkingBlock) {
                            val word = event.word
                            if (word.contains(".") || word.contains("!") || word.contains("?")) {
                                val sentence = currentSentence.toString().trim()
                                if (sentence.isNotEmpty()) {
                                    totalSentences++
                                    // SEQUENTIAL: Call directly (since onSentenceComplete is suspend)
                                    // to preserve order. The implementer (MainViewModel) must 
                                    // handle backgrounding the actual synthesis.
                                    onSentenceComplete(sentence)
                                    currentSentence = StringBuilder()
                                }
                            }
                        }

                        if (event.word.contains("<think>")) {
                            inThinkingBlock = true
                        }

                        // Reasoning Watchdog (The "Bouncer")
                        if (inThinkingBlock && !watchdogTriggered && tokenCount > reasoningThreshold) {
                            Log.w("LlmService", "Reasoning threshold reached ($reasoningThreshold). Forcing Cool Down...")
                            watchdogTriggered = true
                            engine.stop()
                        }
                        
                        if (event.word.contains("</think>")) {
                            inThinkingBlock = false
                        }
                    }
                    is LlmEngine.Event.Done -> {
                        if (watchdogTriggered) return@collect
                        
                        val finalResult = result.toString()
                        val stats = event.metrics?.let {
                            com.ttt.companion.model.PerformanceStats(
                                ttft = it.ttft,
                                totalTime = it.totalTime,
                                tokenCount = it.tokenCount,
                                tokensPerSec = it.tokensPerSec,
                                engine = engineName,
                                backend = computeUnit
                            )
                        }

                        var cleaned = finalResult
                            .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
                            .replace(Regex("\\(\\d+ms\\)$"), "")
                            .trim()
                        
                        cleaned = cleaned
                            .replace(Regex("^(?:<\\|start_header_id\\|>)?assistant(?:<\\|end_header_id\\|>)?\\s*", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("^<\\|im_start\\|>assistant\\s*", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("^\\[/INST]\\s*", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("^<s>\\[INST]\\s*", RegexOption.IGNORE_CASE), "")
                            .replace("*", "")
                            .trim()
                        
                        if (cleaned.isEmpty() && finalResult.contains("</think>")) {
                            finishedDeferred.complete(ChatResult("... (I'm a bit lost, could you say that again?)", stats, 0))
                        } else {
                            finishedDeferred.complete(ChatResult(cleaned, stats, totalSentences))
                        }
                    }
                    is LlmEngine.Event.Error -> {
                        if (!watchdogTriggered) {
                            finishedDeferred.completeExceptionally(Exception(event.message))
                        }
                    }
                    else -> {}
                }
            }
        }

        return try {
            val useCache = context.getSharedPreferences("experimental_prefs", Context.MODE_PRIVATE)
                .getBoolean("use_system_prompt_cache", true)

            val stopWords = mutableListOf("<|im_end|>", "<|eot_id|>", "<|end_of_text|>", "<|endoftext|>", "</s>", "[INST]", "[/INST]", "###")
            if (!forceReasoning) {
                stopWords.add("<think>")
            }
            
            engine.predict(
                prompt = prompt,
                stopWords = stopWords,
                useCache = useCache,
                imagePath = imagePath,
                maxImageDim = maxImageDim
            )
            
            val initialResult = finishedDeferred.await()
            initialResult
        } catch (e: Exception) {
            Log.e("LlmService", "Prediction error on engine ${engine.engineName}: ${e.message}")
            if (!currentIsCpu) {
                Log.w("LlmService", "GPU engine error — automatically failing over to CPU engine (Llama.cpp)...")
                engine.unload()
                engine = getEngine(forceCpu = true)
                lastProfile?.let { engine.loadModel(it, lastContextSize) }
                return chatLocked(
                    history = history,
                    systemPrompt = systemPrompt,
                    characterId = characterId,
                    userName = userName,
                    forceCpu = true,
                    forceReasoning = forceReasoning,
                    reasoningThreshold = reasoningThreshold,
                    nudgeType = nudgeType,
                    useOfficialNudge = useOfficialNudge,
                    onSentenceComplete = onSentenceComplete,
                    imagePath = imagePath,
                    maxImageDim = maxImageDim
                )
            }
            if (result.contains("<think>") && !result.contains("</think>")) {
                 resumeAfterWatchdog(result)
            } else {
                 throw e
            }
        } finally {
            chatJob.cancel()
        }
    }

    private suspend fun resumeAfterWatchdog(
        partialResult: StringBuilder, 
    ): ChatResult {
        Log.i("LlmService", "Resuming after watchdog interruption...")
        val resumedPrompt = partialResult.toString() + "\n... wrap up. </think>\n"
        val result = StringBuilder()
        val finishedDeferred = CompletableDeferred<ChatResult>()
        
        val chatJob = scope.launch {
            engine.events.collect { event ->
                if (event is LlmEngine.Event.Ongoing) result.append(event.word)
                if (event is LlmEngine.Event.Done) {
                    val final = partialResult.toString() + "\n... wrap up. </think>\n" + result.toString()
                    var cleaned = final.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim()
                    cleaned = cleaned
                        .replace(Regex("^(?:<\\|start_header_id\\|>)?assistant(?:<\\|end_header_id\\|>)?\\s*", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("^<\\|im_start\\|>assistant\\s*", RegexOption.IGNORE_CASE), "")
                        .replace("*", "")
                        .trim()
                    finishedDeferred.complete(ChatResult(cleaned))
                }
            }
        }
        
        engine.predict(resumedPrompt, tempOverride = 0.1f)
        val finalResult = finishedDeferred.await()
        chatJob.cancel()
        return finalResult
    }
}
