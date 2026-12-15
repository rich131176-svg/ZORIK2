package ru.zhorik.app.stt

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.Closeable

/**
 * Runs only while Zhorik is speaking. AEC is re-created on the live capture session,
 * Silero gates sustained speech, and T-one transcribes the same microphone stream.
 */
class BargeInController(
    context: Context,
    private val modelStorage: BargeInModelStorage,
    private val currentTtsText: () -> String,
) {
    private val appContext = context.applicationContext

    /**
     * Suspends until capture ends or a non-echo utterance is detected.
     * [onInterruption] is called at most once.
     */
    suspend fun listen(onInterruption: suspend (String) -> Unit) {
        val models = modelStorage.installed()
            ?: throw IllegalStateException("Офлайн-модели перебивания не установлены.")
        val vad = SileroBargeInDetector(models.sileroVad)
        val recognizer = TOneBargeInRecognizer(models.tOneModel, models.tokens)
        try {
            val capture = BargeInAudioCapture { frame ->
                check(frame.aecEnabled) { "AEC выключился во время захвата. Перебивание остановлено." }
                val partial = recognizer.accept(downsampleTo8k(frame.samples))
                if (vad.accept(frame.samples)) {
                    val phrase = recognizer.finish().ifBlank { partial }.trim()
                    when {
                        phrase.isBlank() -> {
                            recognizer.reset()
                            vad.resetLatch()
                        }
                        TtsEchoGuard.isLikelyEcho(phrase, currentTtsText()) -> {
                            recognizer.reset()
                            vad.resetLatch()
                        }
                        else -> {
                            onInterruption(phrase)
                            throw BargeInDetected()
                        }
                    }
                }
            }
            try {
                capture.run()
            } catch (_: BargeInDetected) {
                // Normal one-shot exit after the callback has stopped TTS and submitted the phrase.
            }
        } finally {
            runCatching { recognizer.close() }
            runCatching { vad.close() }
        }
    }

    private fun downsampleTo8k(input: FloatArray): FloatArray {
        if (input.isEmpty()) return input
        val output = FloatArray((input.size + 1) / 2)
        var source = 0
        var target = 0
        while (source < input.size) {
            output[target++] = if (source + 1 < input.size) {
                (input[source] + input[source + 1]) * 0.5f
            } else {
                input[source]
            }
            source += 2
        }
        return output
    }

    private class BargeInDetected : RuntimeException()
}
