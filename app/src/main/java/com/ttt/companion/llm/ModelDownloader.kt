package com.ttt.companion.llm

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ModelDownloader(private val context: Context) {
    private val TAG = "ModelDownloader"

    fun getModelDir(variant: ModelConfig.ModelVariant): File {
        return File(context.filesDir, variant.subDir).also { it.mkdirs() }
    }

    fun getModelFile(variant: ModelConfig.ModelVariant): File {
        val dir = getModelDir(variant)
        return File(dir, "llm.mnn")
    }

    /** True if all required files for the MNN model variant are present and non-empty */
    fun isModelReady(variant: ModelConfig.ModelVariant): Boolean {
        val dir = getModelDir(variant)
        return variant.files.all { fileSpec ->
            val file = File(dir, fileSpec.filename)
            file.exists() && file.length() > 0L
        }
    }

    /**
     * Download all files for the MNN model variant with progress reporting and fallback support.
     */
    suspend fun download(variant: ModelConfig.ModelVariant, onProgress: (DownloadState) -> Unit) {
        if (isModelReady(variant)) {
            onProgress(DownloadState.AlreadyHave)
            return
        }

        val dir = getModelDir(variant)
        for (fileSpec in variant.files) {
            val targetFile = File(dir, fileSpec.filename)
            if (!targetFile.exists() || targetFile.length() == 0L) {
                var success = false
                val urlsToTry = listOfNotNull(fileSpec.url, fileSpec.fallbackUrl)
                
                for ((index, fileUrl) in urlsToTry.withIndex()) {
                    try {
                        Log.i(TAG, "Downloading ${fileSpec.filename} from URL [$index]: $fileUrl")
                        downloadInternal(fileUrl, targetFile, fileSpec.filename, onProgress)
                        success = true
                        break
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to download from $fileUrl: ${e.message}")
                        if (index == urlsToTry.lastIndex) {
                            onProgress(DownloadState.Failed("Failed to download ${fileSpec.filename}: ${e.message}"))
                            return
                        }
                    }
                }
                if (!success) return
            }
        }

        // Post-process llm_config.json to ensure robust sampling parameters & eos_token_id
        val configFile = File(dir, "llm_config.json")
        if (configFile.exists()) {
            try {
                val content = configFile.readText()
                if (!content.contains("repetition_penalty")) {
                    val patched = content.trimEnd().removeSuffix("}") + ",\n    \"temperature\": 0.7,\n    \"top_p\": 0.8,\n    \"repetition_penalty\": 1.15,\n    \"eos_token_id\": 151645\n}"
                    configFile.writeText(patched)
                    Log.i(TAG, "Successfully patched llm_config.json with sampling parameters")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to patch llm_config.json", e)
            }
        }

        onProgress(DownloadState.Done)
    }

    private suspend fun downloadInternal(
        fileUrl: String, 
        targetFile: File, 
        displayLabel: String,
        onProgress: (DownloadState) -> Unit
    ) = withContext(Dispatchers.IO) {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val existingBytes = if (tempFile.exists()) tempFile.length() else 0L

        val url = URL(fileUrl)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout    = 30_000
            setRequestProperty("User-Agent", "TTTCompanion/1.0")
            if (existingBytes > 0) setRequestProperty("Range", "bytes=$existingBytes-")
        }

        val responseCode = conn.responseCode
        if (responseCode !in 200..299) {
            throw Exception("HTTP error code: $responseCode for $fileUrl")
        }

        val contentLength = conn.contentLengthLong
        val totalBytes  = if (contentLength > 0) contentLength + existingBytes else 0L
        var bytesWritten = existingBytes
        var lastUpdateMillis = 0L

        conn.inputStream.use { input ->
            tempFile.outputStream().use { output ->
                val buffer = ByteArray(65536)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    output.write(buffer, 0, read)
                    bytesWritten += read

                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastUpdateMillis > 200L) {
                        lastUpdateMillis = currentTime
                        val pct = if (totalBytes > 0) ((bytesWritten * 100) / totalBytes).toInt() else 0
                        withContext(Dispatchers.Main) {
                            onProgress(DownloadState.Downloading(
                                phase       = SetupPhase.LLM,
                                label       = displayLabel,
                                progressPct = pct,
                                mbReceived  = bytesWritten / 1_048_576f,
                                mbTotal     = totalBytes   / 1_048_576f
                            ))
                        }
                    }
                }
            }
        }
        tempFile.renameTo(targetFile)
    }
}
