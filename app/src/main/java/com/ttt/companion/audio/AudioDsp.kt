package com.ttt.companion.audio

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

data class VoiceCfg(
    val pitch: Float = 1.0f,     // 0.90 .. 1.10
    val formant: Float = 1.0f,   // 0.85 .. 1.15
    val drive: Float = 0.2f      // 0.0 .. 1.0 (saturation)
)

object AudioDsp {

    class Biquad {
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
        private var a1 = 0.0; private var a2 = 0.0
        private var x1 = 0.0; private var x2 = 0.0
        private var y1 = 0.0; private var y2 = 0.0

        fun setHighPass(freq: Double, sr: Double, q: Double = 0.707) {
            val w0 = 2.0 * Math.PI * freq / sr
            val alpha = sin(w0) / (2.0 * q)
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) / 2.0) / a0
            b1 = (-1.0 - cosW0) / a0
            b2 = ((1.0 + cosW0) / 2.0) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setPeaking(freq: Double, sr: Double, q: Double = 1.0, gainDb: Double) {
            val A = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * Math.PI * freq / sr
            val alpha = sin(w0) / (2.0 * q)
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha / A
            b0 = (1.0 + alpha * A) / a0
            b1 = (-2.0 * cosW0) / a0
            b2 = (1.0 - alpha * A) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha / A) / a0
        }

        fun process(inSample: Double): Double {
            val out = b0 * inSample + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = inSample
            y2 = y1
            y1 = out
            return out
        }
    }

    fun processVoice(pcm: FloatArray, sr: Int, cfg: VoiceCfg): FloatArray {
        var out = pcm
        if (out.isEmpty()) return out

        // 1. Formant + Pitch separation: resample(formant) -> timeStretch(formant / pitch)
        if (cfg.formant != 1.0f || cfg.pitch != 1.0f) {
            val targetRate = (sr * cfg.formant).toInt()
            if (targetRate > 4000) {
                out = resample(out, targetRate, sr)
            }
            val stretch = cfg.formant / cfg.pitch
            out = timeStretch(out, stretch)
        }

        // 2. EQ: High-pass ~90 Hz, cut ~400 Hz, presence lift ~3 kHz
        out = applyEq(out, sr)

        // 3. Soft saturation for grit
        if (cfg.drive > 0f) {
            out = softClip(out, cfg.drive)
        }

        return out
    }

    private fun applyEq(samples: FloatArray, sr: Int): FloatArray {
        val hp = Biquad().apply { setHighPass(90.0, sr.toDouble()) }
        val cut = Biquad().apply { setPeaking(400.0, sr.toDouble(), 1.0, -3.0) }
        val lift = Biquad().apply { setPeaking(3000.0, sr.toDouble(), 1.0, 4.0) }

        val out = FloatArray(samples.size)
        for (i in samples.indices) {
            var v = hp.process(samples[i].toDouble())
            v = cut.process(v)
            v = lift.process(v)
            out[i] = v.toFloat().coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun softClip(samples: FloatArray, drive: Float): FloatArray {
        val out = FloatArray(samples.size)
        val k = 1.0f + drive * 5.0f
        for (i in samples.indices) {
            val x = samples[i] * k
            out[i] = (x / (1.0f + abs(x))) / (k / (1.0f + k))
        }
        return out
    }

    private fun resample(samples: FloatArray, targetRate: Int, origRate: Int): FloatArray {
        if (targetRate == origRate || samples.isEmpty()) return samples
        val ratio = origRate.toFloat() / targetRate.toFloat()
        val newSize = (samples.size * (targetRate.toFloat() / origRate.toFloat())).toInt()
        if (newSize <= 0) return samples
        val out = FloatArray(newSize)
        for (i in out.indices) {
            val srcIdx = i * ratio
            val idx0 = srcIdx.toInt().coerceIn(0, samples.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, samples.size - 1)
            val frac = srcIdx - idx0
            out[i] = samples[idx0] * (1.0f - frac) + samples[idx1] * frac
        }
        return out
    }

    private fun timeStretch(samples: FloatArray, stretchFactor: Float): FloatArray {
        if (abs(stretchFactor - 1.0f) < 0.01f || samples.isEmpty()) return samples
        val newSize = (samples.size * stretchFactor).toInt()
        if (newSize <= 0) return samples
        val out = FloatArray(newSize)
        val ratio = 1.0f / stretchFactor
        for (i in out.indices) {
            val srcIdx = i * ratio
            val idx0 = srcIdx.toInt().coerceIn(0, samples.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, samples.size - 1)
            val frac = srcIdx - idx0
            out[i] = samples[idx0] * (1.0f - frac) + samples[idx1] * frac
        }
        return out
    }
}
