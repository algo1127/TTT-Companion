package com.ttt.companion.llm

import android.content.Context
import android.net.Uri
import android.util.Log
import com.geniex.sdk.GenieXSdk
import com.geniex.sdk.LlmWrapper
import com.geniex.sdk.bean.GenerationConfig
import com.geniex.sdk.bean.LlmCreateInput
import com.geniex.sdk.bean.LlmStreamResult
import com.geniex.sdk.bean.ModelConfig as GenieModelConfig
import com.geniex.sdk.bean.SamplerConfig
import com.ttt.companion.model.CharacterProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.File

class GenieXEngine(private val context: Context) : LlmEngine {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _events = MutableSharedFlow<LlmEngine.Event>(extraBufferCapacity = 64)
    override val events = _events.asSharedFlow()

    override val engineName: String = "GenieX"
    override val computeUnit: String 
        get() = currentComputeUnit

    private var currentComputeUnit: String = "GPU"
    private var llmWrapper: LlmWrapper? = null
    private var loadedModelPath: String? = null
    private var currentProfile: CharacterProfile? = null

    override suspend fun loadModel(profile: CharacterProfile, contextSize: Int): LlmService.LoadState {
        if (loadedModelPath == profile.modelPath) {
            return LlmService.LoadState.Ready
        }

        unload()

        return try {
            // Initialize SDK if not already done
            val initDeferred = CompletableDeferred<Boolean>()
            GenieXSdk.getInstance().init(context, object : GenieXSdk.InitCallback {
                override fun onSuccess() { initDeferred.complete(true) }
                override fun onFailure(reason: String) { initDeferred.completeExceptionally(Exception(reason)) }
            })
            initDeferred.await()

            val modelFile = File(profile.modelPath)
            if (!modelFile.exists()) return LlmService.LoadState.Error("Model file not found")

            val prefs = context.getSharedPreferences("llm_prefs", Context.MODE_PRIVATE)
            val modeId = prefs.getString("compute_mode", "hybrid") ?: "hybrid"
            val computeMode = ComputeMode.fromId(modeId)

            currentComputeUnit = when (computeMode) {
                ComputeMode.CPU -> "CPU"
                ComputeMode.GPU -> "GPU"
                ComputeMode.NPU -> "Snapdragon NPU"
                ComputeMode.HYBRID -> "Hybrid (HTP + CPU)"
            }

            val perfCores = CpuUtils.getPerformanceCoreCount()

            val isNpuMode = computeMode == ComputeMode.NPU
            val batchSize = 64
            val uBatchSize = 32
            val maxContext = if (isNpuMode) 2048 else contextSize
            val threads = if (isNpuMode) 4 else perfCores

            val modelConfig = GenieModelConfig(
                nCtx = maxContext,
                nThreads = threads,
                nThreadsBatch = threads,
                nGpuLayers = computeMode.nGpuLayersParam,
                nBatch = batchSize,
                nUBatch = uBatchSize
            )
            Log.d("GenieXEngine", "Initializing GenieX [${computeMode.displayName}] with model='${modelFile.name}', nCtx=$maxContext, nBatch=$batchSize, nUBatch=$uBatchSize, nThreads=$threads, computeUnit='${computeMode.computeUnitParam}', nGpuLayers=${computeMode.nGpuLayersParam}")
            
            val createInput = LlmCreateInput(
                model_path = modelFile.absolutePath,
                config = modelConfig,
                runtime_id = GenieXSdk.PLUGIN_ID_LLAMA_CPP,
                compute_unit = computeMode.computeUnitParam
            )

            val result = LlmWrapper.builder()
                .llmCreateInput(createInput)
                .build()

            val wrapper = result.getOrNull() ?: return LlmService.LoadState.Error("Failed to initialize GenieX")
            
            llmWrapper = wrapper
            loadedModelPath = profile.modelPath
            currentProfile = profile
            
            _events.emit(LlmEngine.Event.Loaded)
            LlmService.LoadState.Ready
        } catch (e: Exception) {
            Log.e("GenieXEngine", "Load error", e)
            LlmService.LoadState.Error(e.message ?: "Unknown error")
        }
    }

    override suspend fun predict(
        prompt: String,
        tempOverride: Float?,
        stopWords: List<String>,
        useCache: Boolean,
        imagePath: String?,
        maxImageDim: Int
    ) {
        Log.d("GenieXEngine", "Predicting with prompt length: ${prompt.length}, useCache: $useCache, image: ${imagePath != null}")
        
        val finalImagePath = if (imagePath?.startsWith("content://") == true) {
            copyUriToTempFile(imagePath)
        } else imagePath

        val wrapper = llmWrapper ?: throw Exception("GenieX not initialized")
        val profile = currentProfile ?: throw Exception("Profile not set")

        val samplerConfig = SamplerConfig(
            temperature = tempOverride ?: profile.temperature,
            repetitionPenalty = 1.1f, // Standard penalty
            presencePenalty = profile.presencePenalty,
            topP = 0.95f
        )
        
        val genConfig = GenerationConfig(
            maxTokens = profile.maxTokens,
            samplerConfig = samplerConfig,
            stopWords = if (stopWords.isNotEmpty()) stopWords.toTypedArray() else null,
            stopCount = stopWords.size,
            imagePaths = if (finalImagePath != null) arrayOf(finalImagePath) else null,
            imageCount = if (finalImagePath != null) 1 else 0
        )

        scope.launch {
            try {
                _events.emit(LlmEngine.Event.Started)
                wrapper.generateStreamFlow(prompt, genConfig).collect { result ->
                    when (result) {
                        is LlmStreamResult.Token -> {
                            _events.emit(LlmEngine.Event.Ongoing(result.text))
                        }
                        is LlmStreamResult.Completed -> {
                            Log.d("GenieXEngine", "Prediction completed")
                            val metrics = LlmEngine.Metrics(
                                ttft = result.profile.ttftMs.toLong(),
                                totalTime = (result.profile.promptTimeMs + result.profile.decodeTimeMs).toLong(),
                                tokenCount = result.profile.generatedTokens.toInt(),
                                tokensPerSec = result.profile.decodingSpeed.toFloat()
                            )
                            _events.emit(LlmEngine.Event.Done(metrics))
                        }
                        is LlmStreamResult.Error -> {
                            _events.emit(LlmEngine.Event.Error(result.throwable.message ?: "Unknown error"))
                        }
                    }
                }
            } catch (e: Exception) {
                _events.emit(LlmEngine.Event.Error(e.message ?: "Prediction error"))
            }
        }
    }

    private fun copyUriToTempFile(uriStr: String): String? {
        return try {
            val uri = Uri.parse(uriStr)
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val tempFile = File(context.cacheDir, "vision_temp.jpg")
            tempFile.outputStream().use { output ->
                inputStream.use { input -> input.copyTo(output) }
            }
            tempFile.absolutePath
        } catch (e: Exception) {
            Log.e("GenieXEngine", "Failed to copy image URI to temp file", e)
            null
        }
    }

    override fun unload() {
        llmWrapper?.destroy()
        llmWrapper = null
        loadedModelPath = null
        currentProfile = null
    }

    override suspend fun stop() {
        llmWrapper?.stopStream()
    }
}
