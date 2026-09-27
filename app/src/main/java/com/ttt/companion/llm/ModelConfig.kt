package com.ttt.companion.llm

import com.ttt.companion.audio.DownloadFile

/**
 * Single source of truth for model identity (Alibaba MNN Engine).
 */
object ModelConfig {

    data class ModelVariant(
        val id: String,
        val displayName: String,
        val description: String,
        val sizeLabel: String,
        val subDir: String,
        val isReasoning: Boolean = false,
        val isRecommended: Boolean = false,
        val isSpecialist: Boolean = false,
        val isMultimodal: Boolean = false,
        val files: List<DownloadFile>
    )

    val LLM_VARIANTS = listOf(
        ModelVariant(
            id = "qwen2.5-3b-instruct-mnn",
            displayName = "Qwen 2.5 3B Instruct (MNN)",
            description = "Optimized with Alibaba MNN for fast Vulkan/CPU execution on mobile.",
            sizeLabel = "~2.37 GB",
            subDir = "models/qwen2.5-3b-instruct-mnn",
            isReasoning = false,
            isRecommended = true,
            files = listOf(
                DownloadFile("config.json", "https://huggingface.co/taobao-mnn/Qwen2.5-3B-Instruct-MNN/resolve/main/config.json", "https://modelscope.cn/models/MNN/Qwen2.5-3B-Instruct-MNN/resolve/master/config.json"),
                DownloadFile("llm_config.json", "https://huggingface.co/taobao-mnn/Qwen2.5-3B-Instruct-MNN/resolve/main/llm_config.json", "https://modelscope.cn/models/MNN/Qwen2.5-3B-Instruct-MNN/resolve/master/llm_config.json"),
                DownloadFile("llm.mnn", "https://huggingface.co/taobao-mnn/Qwen2.5-3B-Instruct-MNN/resolve/main/llm.mnn", "https://modelscope.cn/models/MNN/Qwen2.5-3B-Instruct-MNN/resolve/master/llm.mnn"),
                DownloadFile("llm.mnn.weight", "https://huggingface.co/taobao-mnn/Qwen2.5-3B-Instruct-MNN/resolve/main/llm.mnn.weight", "https://modelscope.cn/models/MNN/Qwen2.5-3B-Instruct-MNN/resolve/master/llm.mnn.weight"),
                DownloadFile("embeddings_bf16.bin", "https://huggingface.co/taobao-mnn/Qwen2.5-3B-Instruct-MNN/resolve/main/embeddings_bf16.bin", "https://modelscope.cn/models/MNN/Qwen2.5-3B-Instruct-MNN/resolve/master/embeddings_bf16.bin"),
                DownloadFile("tokenizer.txt", "https://huggingface.co/taobao-mnn/Qwen2.5-3B-Instruct-MNN/resolve/main/tokenizer.txt", "https://modelscope.cn/models/MNN/Qwen2.5-3B-Instruct-MNN/resolve/master/tokenizer.txt")
            )
        ),
        ModelVariant(
            id = "qwen2.5-7b-instruct-mnn",
            displayName = "Qwen 2.5 7B Instruct (MNN)",
            description = "Higher reasoning ability, heavy RAM usage.",
            sizeLabel = "~4.5 GB",
            subDir = "models/qwen2.5-7b-instruct-mnn",
            isReasoning = false,
            isRecommended = false,
            files = listOf(
                DownloadFile("config.json", "https://huggingface.co/taobao-mnn/Qwen2.5-7B-Instruct-MNN/resolve/main/config.json", "https://modelscope.cn/models/MNN/Qwen2.5-7B-Instruct-MNN/resolve/master/config.json"),
                DownloadFile("llm_config.json", "https://huggingface.co/taobao-mnn/Qwen2.5-7B-Instruct-MNN/resolve/main/llm_config.json", "https://modelscope.cn/models/MNN/Qwen2.5-7B-Instruct-MNN/resolve/master/llm_config.json"),
                DownloadFile("llm.mnn", "https://huggingface.co/taobao-mnn/Qwen2.5-7B-Instruct-MNN/resolve/main/llm.mnn", "https://modelscope.cn/models/MNN/Qwen2.5-7B-Instruct-MNN/resolve/master/llm.mnn"),
                DownloadFile("llm.mnn.weight", "https://huggingface.co/taobao-mnn/Qwen2.5-7B-Instruct-MNN/resolve/main/llm.mnn.weight", "https://modelscope.cn/models/MNN/Qwen2.5-7B-Instruct-MNN/resolve/master/llm.mnn.weight"),
                DownloadFile("embeddings_bf16.bin", "https://huggingface.co/taobao-mnn/Qwen2.5-7B-Instruct-MNN/resolve/main/embeddings_bf16.bin", "https://modelscope.cn/models/MNN/Qwen2.5-7B-Instruct-MNN/resolve/master/embeddings_bf16.bin"),
                DownloadFile("tokenizer.txt", "https://huggingface.co/taobao-mnn/Qwen2.5-7B-Instruct-MNN/resolve/main/tokenizer.txt", "https://modelscope.cn/models/MNN/Qwen2.5-7B-Instruct-MNN/resolve/master/tokenizer.txt")
            )
        ),
        ModelVariant(
            id = "qwen2.5-0.5b-architect-mnn",
            displayName = "Qwen 2.5 0.5B Architect (MNN)",
            description = "Tiny MNN model used for organizing and cleaning memory.",
            sizeLabel = "~350 MB",
            subDir = "models/architect-mnn",
            isReasoning = false,
            isSpecialist = true,
            files = listOf(
                DownloadFile("config.json", "https://huggingface.co/taobao-mnn/Qwen2.5-0.5B-Instruct-MNN/resolve/main/config.json", "https://modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/resolve/master/config.json"),
                DownloadFile("llm_config.json", "https://huggingface.co/taobao-mnn/Qwen2.5-0.5B-Instruct-MNN/resolve/main/llm_config.json", "https://modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/resolve/master/llm_config.json"),
                DownloadFile("llm.mnn", "https://huggingface.co/taobao-mnn/Qwen2.5-0.5B-Instruct-MNN/resolve/main/llm.mnn", "https://modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/resolve/master/llm.mnn"),
                DownloadFile("llm.mnn.weight", "https://huggingface.co/taobao-mnn/Qwen2.5-0.5B-Instruct-MNN/resolve/main/llm.mnn.weight", "https://modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/resolve/master/llm.mnn.weight"),
                DownloadFile("embeddings_bf16.bin", "https://huggingface.co/taobao-mnn/Qwen2.5-0.5B-Instruct-MNN/resolve/main/embeddings_bf16.bin", "https://modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/resolve/master/embeddings_bf16.bin"),
                DownloadFile("tokenizer.txt", "https://huggingface.co/taobao-mnn/Qwen2.5-0.5B-Instruct-MNN/resolve/main/tokenizer.txt", "https://modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/resolve/master/tokenizer.txt")
            )
        )
    )

    fun getLlmVariant(id: String): ModelVariant =
        LLM_VARIANTS.find { it.id == id } ?: LLM_VARIANTS.first()

    val DEFAULT_LLM = LLM_VARIANTS.first()
}
