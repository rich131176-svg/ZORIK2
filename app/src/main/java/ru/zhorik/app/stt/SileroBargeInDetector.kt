package ru.zhorik.app.stt

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Silero probability gate for the continuous 16 kHz microphone stream.
 * Speech must remain above threshold for 400 ms. Echo rejection is a separate gate.
 */
class SileroBargeInDetector(modelFile: File) : AutoCloseable {
    private val vad: Vad
    private val window = FloatArray(WINDOW_SIZE)
    private var filled = 0
    private var speechSamples = 0L
    private var latched = false

    init {
        require(modelFile.isFile && modelFile.length() > 0L) { "Silero VAD model file is missing." }
        vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = modelFile.absolutePath,
                    threshold = SPEECH_THRESHOLD,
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

    /** Returns true once when speech probability stays high for 400 ms. */
    @Synchronized
    fun accept(samples: FloatArray): Boolean {
        if (latched || samples.isEmpty()) return false
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(WINDOW_SIZE - filled, samples.size - offset)
            samples.copyInto(window, filled, offset, offset + count)
            filled += count
            offset += count
            if (filled == WINDOW_SIZE) {
                val probability = vad.compute(window)
                if (probability >= SPEECH_THRESHOLD) {
                    speechSamples += WINDOW_SIZE.toLong()
                    if (speechSamples >= MIN_SPEECH_SAMPLES) {
                        latched = true
                        filled = 0
                        return true
                    }
                } else {
                    speechSamples = 0L
                }
                filled = 0
            }
        }
        return false
    }

    @Synchronized
    fun resetLatch() {
        latched = false
        filled = 0
        speechSamples = 0
        vad.reset()
    }

    @Synchronized
    override fun close() = vad.release()

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_SIZE = 512
        const val SPEECH_THRESHOLD = 0.62f
        const val MIN_SPEECH_HOLD_MS = 240L
        const val MIN_SPEECH_SAMPLES = SAMPLE_RATE * MIN_SPEECH_HOLD_MS / 1000
    }
}
