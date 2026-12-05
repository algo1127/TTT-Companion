package com.ttt.companion.llm

/**
 * Single source of truth for model identity.
 * Now supports multiple LLM variants.
 */
object ModelConfig {

    enum class ChatTemplate {
        CHAT_ML,
        LLAMA_3,
        MINISTRAL
    }

    data class ModelVariant(
        val id: String,
        val displayName: String,
        val description: String,
        val sizeLabel: String,
        val downloadSizeGb: Float,
        val recommendedRamGb: Float,
        val url: String,
        val filename: String,
        val subDir: String,
        val isReasoning: Boolean,
        val isRecommended: Boolean = false,
        val isSpecialist: Boolean = false,
        val isMultimodal: Boolean = false,
        val mmprojUrl: String? = null,
        val mmprojFilename: String? = null,
        val chatTemplate: ChatTemplate = ChatTemplate.CHAT_ML
    )

    val LLM_VARIANTS = listOf(
        ModelVariant(
            id = "qwen2.5-7b-instruct",
            displayName = "Qwen 2.5 7B Instruct",
            description = "The 7B heavy-hitter. Exceptional reasoning and knowledge, but very heavy on RAM.",
            sizeLabel = "~4.7 GB",
            downloadSizeGb = 4.7f,
            recommendedRamGb = 5.5f,
            url = "https://huggingface.co/unsloth/Qwen2.5-7B-Instruct-GGUF/resolve/main/Q4_K_M.gguf",
            filename = "qwen2.5-7b-instruct-q4_k_m.gguf",
            subDir = "models/qwen2.5-7b-instruct",
            isReasoning = false,
            isRecommended = false
        ),
        ModelVariant(
            id = "qwen2.5-omni-3b",
            displayName = "Qwen 2.5 Omni 3B",
            description = "State-of-the-art multimodal model. Optimized for real-time speech and vision. (Recommended Context: 8192)",
            sizeLabel = "~4.8 GB",
            downloadSizeGb = 4.8f,
            recommendedRamGb = 5.5f,
            url = "https://huggingface.co/unsloth/Qwen2.5-Omni-3B-GGUF/resolve/main/Qwen2.5-Omni-3B-Q4_K_M.gguf",
            filename = "qwen2.5-omni-3b-q4_k_m.gguf",
            subDir = "models/qwen2.5-omni-3b",
            isReasoning = false,
            isRecommended = true,
            isMultimodal = true,
            mmprojUrl = "https://huggingface.co/unsloth/Qwen2.5-Omni-3B-GGUF/resolve/main/mmproj-F16.gguf",
            mmprojFilename = "mmproj-omni-f16.gguf"
        ),
        ModelVariant(
            id = "qwen3-vl-4b-instruct",
            displayName = "Qwen 3 VL 4B",
            description = "Multimodal-ready and highly efficient instruction-tuned model.",
            sizeLabel = "~3.2 GB",
            downloadSizeGb = 3.2f,
            recommendedRamGb = 3.8f,
            url = "https://huggingface.co/unsloth/Qwen3-VL-4B-Instruct-GGUF/resolve/main/Qwen3-VL-4B-Instruct-Q4_0.gguf",
            filename = "qwen3-vl-4b-instruct-q4_0.gguf",
            subDir = "models/qwen3-vl-4b-instruct",
            isReasoning = false,
            isRecommended = false,
            isMultimodal = true
        ),
        ModelVariant(
            id = "qwen3-4b-instruct",
            displayName = "Qwen 3 4B Instruct",
            description = "High performance, stable, and efficient. No internal monologue.",
            sizeLabel = "~2.7 GB",
            downloadSizeGb = 2.7f,
            recommendedRamGb = 3.2f,
            url = "https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/main/Qwen3-4B-Instruct-2507-Q4_K_M.gguf",
            filename = "qwen3-4b-instruct-q4_k_m.gguf",
            subDir = "models/qwen3-4b-instruct",
            isReasoning = false,
            isRecommended = false
        ),
        ModelVariant(
            id = "qwen2.5-3b-instruct",
            displayName = "Qwen 2.5 3B Instruct",
            description = "Lightweight, very fast, and extremely stable.",
            sizeLabel = "~1.9 GB",
            downloadSizeGb = 1.9f,
            recommendedRamGb = 2.3f,
            url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            filename = "qwen2.5-3b-instruct-q4_k_m.gguf",
            subDir = "models/qwen2.5-3b-instruct",
            isReasoning = false,
            isRecommended = true
        ),
        ModelVariant(
            id = "qwen3.5-4b-reasoning",
            displayName = "Qwen 3.5 4B (Reasoning)",
            description = "[EXPERIMENTAL] Uses a thinking chain. Highly prone to glitches and slow inference.",
            sizeLabel = "~2.7 GB",
            downloadSizeGb = 2.7f,
            recommendedRamGb = 3.2f,
            url = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Q4_K_M.gguf",
            filename = "qwen3-4b-reasoning-q4_k_m.gguf",
            subDir = "models/qwen3-4b-reasoning",
            isReasoning = true,
            isRecommended = false
        ),
        ModelVariant(
            id = "impish-llama-3b",
            displayName = "Impish LLAMA 3B",
            description = "High quality Q6_K quantized Llama-3B model. Expressive and conversational.",
            sizeLabel = "~2.6 GB",
            downloadSizeGb = 2.6f,
            recommendedRamGb = 2.8f,
            url = "https://huggingface.co/mradermacher/Impish_LLAMA_3B-GGUF/resolve/main/Impish_LLAMA_3B.Q6_K.gguf",
            filename = "Impish_LLAMA_3B.Q6_K.gguf",
            subDir = "models/impish-llama-3b",
            isReasoning = false,
            isRecommended = false,
            chatTemplate = ChatTemplate.LLAMA_3
        ),
        ModelVariant(
            id = "ministral-3-3b-instruct",
            displayName = "Ministral 3 3B Instruct",
            description = "Ministral 3 3B Instruct model. Fast, efficient, and highly capable.",
            sizeLabel = "~2.6 GB",
            downloadSizeGb = 2.6f,
            recommendedRamGb = 3.2f,
            url = "https://huggingface.co/unsloth/Ministral-3-3B-Instruct-2512-GGUF/resolve/main/Ministral-3-3B-Instruct-2512-Q6_K.gguf",
            filename = "Ministral-3-3B-Instruct-2512-Q6_K.gguf",
            subDir = "models/ministral-3-3b-instruct",
            isReasoning = false,
            isRecommended = false,
            chatTemplate = ChatTemplate.MINISTRAL
        ),
        ModelVariant(
            id = "qwen2.5-0.5b-architect",
            displayName = "Qwen 2.5 0.5B (Architect)",
            description = "Tiny model used for organizing and cleaning memory. Runs in background.",
            sizeLabel = "~350 MB",
            downloadSizeGb = 0.35f,
            recommendedRamGb = 0.5f,
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            filename = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            subDir = "models/architect",
            isReasoning = false,
            isSpecialist = true
        )
    )

    fun getLlmVariant(id: String): ModelVariant =
        LLM_VARIANTS.find { it.id == id } ?: LLM_VARIANTS.first()

    fun getVariantForPath(path: String): ModelVariant? =
        LLM_VARIANTS.find { variant ->
            path.contains(variant.subDir, ignoreCase = true) ||
            path.contains(variant.filename, ignoreCase = true)
        }

    val DEFAULT_LLM = LLM_VARIANTS.first()

    // Legacy fields for backward compatibility during refactor
    const val MODEL_DIR = "models/qwen3.5-4b"
    const val MODEL_FILENAME = "qwen3.5-4b-q4_k_m.gguf"
}
