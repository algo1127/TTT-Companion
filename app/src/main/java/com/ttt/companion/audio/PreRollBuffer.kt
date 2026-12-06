package com.ttt.companion.audio

import kotlin.math.max

/**
 * High-performance circular pre-roll audio ring buffer for 16 kHz mono float PCM.
 * Maintains an absolute sample counter [total] to track audio time without clock drift.
 */
class PreRollBuffer(private val cap: Int = AudioConfig.STT_SAMPLE_RATE) {
    private val data = FloatArray(cap)
    private var pos = 0
    private var filled = 0
    private var total = 0L

    @Synchronized
    fun write(chunk: FloatArray) {
        for (s in chunk) {
            data[pos] = s
            pos = (pos + 1) % cap
        }
        total += chunk.size
        filled = minOf(filled + chunk.size, cap)
    }

    @Synchronized
    fun now(): Long = total

    /**
     * Retrieves recent samples from the ring buffer.
     * If [after] > 0, returns only samples written after that absolute sample index.
     */
    @Synchronized
    fun snapshot(after: Long = 0L): FloatArray {
        val oldest = total - filled
        val skip = maxOf(0L, after - oldest).toInt()
        val n = filled - skip
        if (n <= 0) return FloatArray(0)
        val start = (pos - filled + skip + cap) % cap
        return FloatArray(n) { i ->
            data[(start + i) % cap]
        }
    }

    @Synchronized
    fun clear() {
        pos = 0
        filled = 0
        total = 0L
        data.fill(0f)
    }
}
