package ru.zhorik.app.stt

import android.content.Context

/**
 * Runs only while Zhorik is speaking. AEC is created on the live capture session,
 * Silero gates sustained speech, and T-one transcribes the user's voice after trigger.
 */
class BargeInController(
    context: Context,
    private val modelStorage: BargeInModelStorage,
) {
    @Suppress("unused")
    private val applicationContext = context.applicationContext

    /**
     * Suspends until capture ends or one non-echo utterance is detected.
     * Playback is stopped immediately after the 400 ms VAD trigger. ASR then gets
     * the 500 ms pre-roll plus post-trigger audio before final decoding.
     */
    suspend fun listen(
        ttsText: String,
        onSpeechDetected: suspend () -> Unit,
        onInterruption: suspend (String) -> Unit,
    ) {
        val models = modelStorage.installed()
            ?: throw IllegalStateException("Офлайн-модели перебивания не установлены.")
        val vad = SileroBargeInDetector(models.sileroVad)
        val recognizer = TOneBargeInRecognizer(models.tOneModel, models.tokens)
        try {
            var triggered = false
            var postTriggerSamples = 0L
            val capture = BargeInAudioCapture { frame ->
                check(frame.aecEnabled) { "AEC выключился во время захвата. Перебивание остановлено." }
                if (!triggered) {
                    if (frame.rms < MIN_SPEECH_RMS) {
                        vad.resetLatch()
                    } else if (vad.accept(frame.samples)) {
                        // Decode from the 500 ms rolling buffer, not from TTS playback history.
                        recognizer.reset()
                        val preRollText = recognizer.accept(downsampleTo8k(frame.preRoll))
                        if (TtsEchoGuard.isLikelyEcho(preRollText, ttsText)) {
                            recognizer.reset()
                            vad.resetLatch()
                        } else {
                            triggered = true
                            onSpeechDetected()
                        }
                    }
                } else {
                    recognizer.accept(downsampleTo8k(frame.samples))
                    postTriggerSamples += frame.samples.size
                    if (postTriggerSamples >= POST_TRIGGER_SAMPLES) {
                        val phrase = recognizer.finish().trim()
                        if (phrase.isNotBlank() && !TtsEchoGuard.isLikelyEcho(phrase, ttsText)) {
                            onInterruption(phrase)
                        }
                        throw BargeInDetected()
                    }
                }
            }
            try {
                capture.run()
            } catch (_: BargeInDetected) {
                // Normal one-shot exit after the phrase has been processed.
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

    companion object {
        private const val MIN_SPEECH_RMS = 0.008f
        private const val POST_TRIGGER_CAPTURE_MS = 1_200L
        private const val POST_TRIGGER_SAMPLES =
            BargeInAudioCapture.SAMPLE_RATE * POST_TRIGGER_CAPTURE_MS / 1_000L
    }
}
