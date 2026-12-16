package ru.zhorik.app.stt

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Silero probability gate for the continuous 16 kHz microphone stream.
 * Speech must stay above threshold for MIN_SPEECH_HOLD_MS; short dips (up to
 * MAX_MISSED_WINDOWS windows, about 100 ms) do not restart the count.
 * Echo rejection is a separate gate. After the trigger, [trackSilence] measures
 * the pause that ends the user's phrase.
 */
class SileroBargeInDetector(modelFile: File) : AutoCloseable {
    private val vad: Vad
    private val window = FloatArray(WINDOW_SIZE)
    private var filled = 0
    private var speechSamples = 0L
    private var misses = 0
    private var silenceSamples = 0L
    private var latched = false

    /** Time (System.nanoTime) of the first speech window of the current run, 0 if none. */
    @Volatile
    var speechRunStartNanos = 0L
        private set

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

    /** Returns true once when speech probability stays high for MIN_SPEECH_HOLD_MS. */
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
                    if (speechSamples == 0L) speechRunStartNanos = System.nanoTime()
                    misses = 0
                    speechSamples += WINDOW_SIZE.toLong()
                    if (speechSamples >= MIN_SPEECH_SAMPLES) {
                        latched = true
                        filled = 0
                        silenceSamples = 0L
                        return true
                    }
                } else if (speechSamples > 0L) {
                    misses++
                    if (misses > MAX_MISSED_WINDOWS) {
                        speechSamples = 0L
                        misses = 0
                        speechRunStartNanos = 0L
                    }
                }
                filled = 0
            }
        }
        return false
    }

    /**
     * Use after [accept] returned true. Returns how many samples of continuous silence
     * have passed since the last speech window.
     */
    @Synchronized
    fun trackSilence(samples: FloatArray): Long {
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(WINDOW_SIZE - filled, samples.size - offset)
            samples.copyInto(window, filled, offset, offset + count)
            filled += count
            offset += count
            if (filled == WINDOW_SIZE) {
                val probability = vad.compute(window)
                if (probability >= SILENCE_EXIT_THRESHOLD) {
                    silenceSamples = 0L
                } else {
                    silenceSamples += WINDOW_SIZE.toLong()
                }
                filled = 0
            }
        }
        return silenceSamples
    }

    @Synchronized
    fun resetLatch() {
        latched = false
        filled = 0
        speechSamples = 0
        misses = 0
        silenceSamples = 0L
        speechRunStartNanos = 0L
        vad.reset()
    }

    @Synchronized
    override fun close() = vad.release()

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_SIZE = 512
        const val SPEECH_THRESHOLD = 0.62f
        const val SILENCE_EXIT_THRESHOLD = 0.40f
        const val MIN_SPEECH_HOLD_MS = 240L
        const val MIN_SPEECH_SAMPLES = SAMPLE_RATE * MIN_SPEECH_HOLD_MS / 1000
        const val MAX_MISSED_WINDOWS = 3
    }
}
