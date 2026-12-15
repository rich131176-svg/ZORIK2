package ru.zhorik.app.stt

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Silero VAD gate for the continuous 16 kHz microphone stream.
 * It only detects speech; echo rejection and ASR text comparison remain separate gates.
 */
class SileroBargeInDetector(modelFile: File) : AutoCloseable {
    private val vad: Vad
    private var speechStartedAtMs: Long? = null
    private var latched = false

    init {
        require(modelFile.isFile && modelFile.length() > 0L) { "Silero VAD model file is missing." }
        vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = modelFile.absolutePath,
                    threshold = 0.62f,
                    minSilenceDuration = 0.20f,
                    minSpeechDuration = 0.15f,
                    windowSize = WINDOW_SIZE,
                    maxSpeechDuration = 5.0f,
                ),
                sampleRate = SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
            ),
        )
    }

    /**
     * Returns true once after speech remains active for the configured hold time.
     * Call resetLatch() after the current interruption has been consumed.
     */
    @Synchronized
    fun accept(samples: FloatArray, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (latched || samples.isEmpty()) return false
        vad.acceptWaveform(samples)
        val active = vad.isSpeechDetected()
        if (!active) {
            speechStartedAtMs = null
            return false
        }
        val started = speechStartedAtMs ?: nowMs.also { speechStartedAtMs = it }
        if (nowMs - started >= MIN_SPEECH_HOLD_MS) {
            latched = true
            return true
        }
        return false
    }

    @Synchronized
    fun resetLatch() {
        latched = false
        speechStartedAtMs = null
        vad.reset()
    }

    @Synchronized
    override fun close() = vad.release()

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_SIZE = 512
        const val MIN_SPEECH_HOLD_MS = 400L
    }
}
