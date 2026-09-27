package com.ttt.companion.memory

import android.content.Context
import com.ttt.companion.llm.LlmService
import com.ttt.companion.llm.ModelConfig
import com.ttt.companion.llm.ModelDownloader
import com.ttt.companion.model.ChatMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Memory Architect service for extracting and formatting user facts for vector memory.
 */
class MemoryArchitect(private val context: Context) {
    private val TAG = "MemoryArchitect"
    private val downloader = ModelDownloader(context)

    suspend fun process(history: List<ChatMessage>, llmService: LlmService? = null): List<String> = withContext(Dispatchers.IO) {
        val lastUserMessage = history.lastOrNull { it.role == "user" }?.content ?: return@withContext emptyList()
        val fact = formatFact(lastUserMessage)
        if (fact.isNotBlank()) listOf(fact) else emptyList()
    }

    suspend fun formatManualMemory(text: String, llmService: LlmService? = null): String = withContext(Dispatchers.IO) {
        formatFact(text)
    }

    private fun formatFact(input: String): String {
        val cleaned = input.trim()
            .replace(Regex("(?i)^(i am|i live in|i like|i love)\\s+"), "User ")
        return if (cleaned.startsWith("User ", ignoreCase = true)) {
            cleaned
        } else {
            "User: $cleaned"
        }
    }

    fun isReady(): Boolean {
        val variant = ModelConfig.LLM_VARIANTS.find { it.isSpecialist } ?: return false
        return downloader.isModelReady(variant)
    }
}
