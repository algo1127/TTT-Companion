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

class LlmService(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var engine: LlmEngine = MnnEngine(context)
    private val vectorMemory = com.ttt.companion.memory.VectorMemoryManager(context)

    val engineName: String get() = engine.engineName
    val computeUnit: String get() = engine.computeUnit

    private var lastProfile: CharacterProfile? = null
    private var lastContextSize: Int = 2048

    sealed class LoadState {
        data object Idle    : LoadState()
        data object Loading : LoadState()
        data object Ready   : LoadState()
        data class Error(val message: String) : LoadState()
    }

    suspend fun loadModel(profile: CharacterProfile, contextSize: Int = 2048): LoadState {
        Log.d("LlmService", "Loading model via engine: ${engine::class.simpleName}")
        lastProfile = profile
        lastContextSize = contextSize
        return engine.loadModel(profile, contextSize)
    }

    fun unload() {
        engine.unload()
    }

    suspend fun reloadLastModel(): LoadState {
        val profile = lastProfile ?: return LoadState.Idle
        Log.i("LlmService", "Reloading last model: ${profile.name}")
        return engine.loadModel(profile, lastContextSize)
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
    ): ChatResult {
        // Long-Term Memory Retrieval
        val memoryEnabled = context.getSharedPreferences("llm_prefs", Context.MODE_PRIVATE)
            .getBoolean("long_term_memory_enabled", false)
        
        val relevantMemory = if (memoryEnabled) {
            vectorMemory.findRelevant(characterId, history.lastOrNull { it.role == "user" }?.content ?: "")
        } else ""

        // Dynamic Tool Injection
        val lastUserMessage = history.lastOrNull { it.role == "user" }?.content ?: ""
        val detectedTools = com.ttt.companion.tools.IntentClassifier.classify(lastUserMessage)
        val dynamicTools = com.ttt.companion.tools.ToolDefinitions.getDynamicPrompt(detectedTools)
        
        val prompt = buildString {
            // 1. SYSTEM CORE
            append("<|im_start|>system\n")
            
            append("CORE IDENTITY:\n")
            append("- Your name is Aria.\n")
            append("- The person you are talking to is named $userName.\n\n")

            // User-defined personality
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
            
            append("<|im_end|>\n")
            
            // 2. CHAT HISTORY
            val historySubset = history.takeLast(10)
            historySubset.forEachIndexed { index, msg ->
                val role = if (msg.role == "user") "user" else "assistant"
                val cleanedContent = msg.content
                    .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
                    .trim()

                append("<|im_start|>$role\n")
                append(cleanedContent)
                append("\n<|im_end|>\n")
            }
            
            // 3. GENERATION START
            append("<|im_start|>assistant\n")
        }
        
        Log.d("LlmService", "Prompt: $prompt")

        val result = StringBuilder()
        val finishedDeferred = CompletableDeferred<ChatResult>()

        val chatJob = scope.launch {
            var tokenCount = 0
            var currentSentence = StringBuilder()
            var totalSentences = 0

            engine.events.collect { event ->
                when (event) {
                    is LlmEngine.Event.Ongoing -> {
                        tokenCount++
                        result.append(event.word)
                        currentSentence.append(event.word)
                        
                        if (onSentenceComplete != null) {
                            val word = event.word
                            if (word.contains(".") || word.contains("!") || word.contains("?")) {
                                val sentence = currentSentence.toString().trim()
                                if (sentence.isNotEmpty()) {
                                    totalSentences++
                                    onSentenceComplete(sentence)
                                    currentSentence = StringBuilder()
                                }
                            }
                        }
                    }
                    is LlmEngine.Event.Done -> {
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

                        val cleaned = finalResult.trim()
                        finishedDeferred.complete(ChatResult(cleaned, stats, totalSentences))
                    }
                    is LlmEngine.Event.Error -> {
                        finishedDeferred.completeExceptionally(Exception(event.message))
                    }
                    else -> {}
                }
            }
        }

        return try {
            val stopWords = listOf("<|im_end|>", "<|endoftext|>", "###")
            
            engine.predict(
                prompt = prompt,
                stopWords = stopWords,
                useCache = true,
                imagePath = imagePath,
                maxImageDim = maxImageDim
            )
            
            finishedDeferred.await()
        } finally {
            chatJob.cancel()
        }
    }
}
