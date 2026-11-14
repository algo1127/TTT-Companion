package com.ttt.companion.llm

/**
 * Single source of truth for model identity.
 * Now supports multiple LLM variants.
 */
object ModelConfig {

    data class ModelVariant(
        val id: String,
        val displayName: String,
        val description: String,
        val sizeLabel: String,
        val url: String,
        val filename: String,
        val subDir: String,
        val isReasoning: Boolean,
        val isRecommended: Boolean = false,
        val isSpecialist: Boolean = false,
        val isMultimodal: Boolean = false,
        val mmprojUrl: String? = null,
        val mmprojFilename: String? = null,
        val isNpuCompatible: Boolean = false
    )

    val LLM_VARIANTS = listOf(
        ModelVariant(
            id = "qwen2.5-7b-instruct",
            displayName = "Qwen 2.5 7B Instruct",
            description = "The 7B heavy-hitter. Exceptional reasoning and knowledge, but very heavy on RAM.",
            sizeLabel = "~4.7 GB",
            url = "https://huggingface.co/unsloth/Qwen2.5-7B-Instruct-GGUF/resolve/main/Q4_K_M.gguf",
            filename = "qwen2.5-7b-instruct-q4_k_m.gguf",
            subDir = "models/qwen2.5-7b-instruct",
            isReasoning = false,
            isRecommended = false,
            isNpuCompatible = false
        ),
        ModelVariant(
            id = "qwen2.5-omni-3b",
            displayName = "Qwen 2.5 Omni 3B",
            description = "State-of-the-art multimodal model. Optimized for real-time speech and vision. (Recommended Context: 8192)",
            sizeLabel = "~1.9 GB",
            url = "https://huggingface.co/unsloth/Qwen2.5-Omni-3B-GGUF/resolve/main/Q4_K_M.gguf",
            filename = "qwen2.5-omni-3b-q4_k_m.gguf",
            subDir = "models/qwen2.5-omni-3b",
            isReasoning = false,
            isRecommended = true,
            isMultimodal = true,
            mmprojUrl = "https://huggingface.co/unsloth/Qwen2.5-Omni-3B-GGUF/resolve/main/mmproj-F16.gguf",
            mmprojFilename = "mmproj-omni-f16.gguf",
            isNpuCompatible = false
        ),
        ModelVariant(
            id = "qwen3-vl-4b-instruct",
            displayName = "Qwen 3 VL 4B (Q4_0)",
            description = "Multimodal-ready and highly efficient instruction-tuned model.",
            sizeLabel = "~2.6 GB",
            url = "https://huggingface.co/unsloth/Qwen3-VL-4B-Instruct-GGUF/resolve/main/Q4_0.gguf",
            filename = "qwen3-vl-4b-instruct-q4_0.gguf",
            subDir = "models/qwen3-vl-4b-instruct",
            isReasoning = false,
            isRecommended = false,
            isMultimodal = true,
            isNpuCompatible = true
        ),
        ModelVariant(
            id = "qwen3-4b-instruct",
            displayName = "Qwen 3 4B Instruct",
            description = "High performance, stable, and efficient. No internal monologue.",
            sizeLabel = "~2.7 GB",
            url = "https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/main/Q4_K_M.gguf",
            filename = "qwen3-4b-instruct-q4_k_m.gguf",
            subDir = "models/qwen3-4b-instruct",
            isReasoning = false,
            isRecommended = false,
            isNpuCompatible = false
        ),
        ModelVariant(
            id = "qwen2.5-3b-instruct",
            displayName = "Qwen 2.5 3B Instruct (Q4_0)",
            description = "Lightweight, fast, stable, and NPU-compatible Q4_0 quantized model.",
            sizeLabel = "~1.9 GB",
            url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_0.gguf",
            filename = "qwen2.5-3b-instruct-q4_0.gguf",
            subDir = "models/qwen2.5-3b-instruct-q4_0",
            isReasoning = false,
            isRecommended = true,
            isNpuCompatible = true
        ),
        ModelVariant(
            id = "qwen3.5-4b-reasoning",
            displayName = "Qwen 3.5 4B (Reasoning)",
            description = "[EXPERIMENTAL] Uses a thinking chain. Highly prone to glitches and slow inference.",
            sizeLabel = "~2.7 GB",
            url = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Q4_K_M.gguf",
            filename = "qwen3-4b-reasoning-q4_k_m.gguf",
            subDir = "models/qwen3.5-4b-reasoning",
            isReasoning = true,
            isRecommended = false
        ),
        ModelVariant(
            id = "qwen2.5-0.5b-architect",
            displayName = "Qwen 2.5 0.5B (Architect)",
            description = "Tiny model used for organizing and cleaning memory. Runs in background.",
            sizeLabel = "~350 MB",
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            filename = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            subDir = "models/architect",
            isReasoning = false,
            isSpecialist = true
        )
    )

    fun getLlmVariant(id: String): ModelVariant =
        LLM_VARIANTS.find { it.id == id } ?: LLM_VARIANTS.first()

    val DEFAULT_LLM = LLM_VARIANTS.first()

    // Legacy fields for backward compatibility during refactor
    const val MODEL_DIR = "models/qwen3.5-4b"
    const val MODEL_FILENAME = "qwen3.5-4b-q4_k_m.gguf"
}
