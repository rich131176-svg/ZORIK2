package ru.zhorik.app.stt

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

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

    private sealed interface AsrMsg {
        object Reset : AsrMsg
        class Audio(val samples: FloatArray) : AsrMsg
    }

    /**
     * Suspends until capture ends or one non-echo utterance is detected.
     * Playback is stopped right after the Silero trigger (about 240 ms of speech).
     * The phrase ends after END_SILENCE_MS of silence (hard cap MAX_PHRASE_MS).
     * Recognition runs on a separate coroutine so the microphone read loop is never blocked.
     * [onFinish] receives how long the final recognition took after the phrase ended, in ms.
     */
    suspend fun listen(
        ttsText: String,
        onSpeechDetected: suspend () -> Unit,
        onInterruption: suspend (String) -> Unit,
        onTiming: suspend (String) -> Unit = {},
        onFinish: suspend (Long) -> Unit = {},
    ) {
        val models = modelStorage.installed()
            ?: throw IllegalStateException("Офлайн-модели перебивания не установлены.")
        val vad = SileroBargeInDetector(models.sileroVad)
        val recognizer = TOneBargeInRecognizer(models.tOneModel, models.tokens)
        try {
            coroutineScope {
                val queue = Channel<AsrMsg>(Channel.UNLIMITED)
                val asrJob = launch(Dispatchers.Default) {
                    for (msg in queue) {
                        when (msg) {
                            is AsrMsg.Reset -> recognizer.reset()
                            is AsrMsg.Audio -> recognizer.accept(msg.samples)
                        }
                    }
                }
                try {
                    var triggered = false
                    var triggerNanos = 0L
                    val recentRms = FloatArray(RMS_GATE_FRAMES)
                    var recentIndex = 0
                    var quietFrames = 0
                    val capture = BargeInAudioCapture { frame ->
                        check(frame.aecEnabled) { "AEC выключился во время захвата. Перебивание остановлено." }
                        if (!triggered) {
                            recentRms[recentIndex] = frame.rms
                            recentIndex = (recentIndex + 1) % recentRms.size
                            var peak = 0f
                            for (value in recentRms) if (value > peak) peak = value
                            if (peak < MIN_SPEECH_RMS) {
                                // Quiet for the whole gate window. Reset only after a real pause,
                                // not on every quiet 20 ms frame inside normal speech.
                                quietFrames++
                                if (quietFrames >= RESET_AFTER_QUIET_FRAMES) {
                                    vad.resetLatch()
                                    quietFrames = 0
                                }
                            } else {
                                quietFrames = 0
                                if (vad.accept(frame.samples)) {
                                    triggered = true
                                    val detectedNanos = System.nanoTime()
                                    val runStart = vad.speechRunStartNanos
                                    // Stop playback first; recovering the phrase start comes after.
                                    onSpeechDetected()
                                    val stoppedNanos = System.nanoTime()
                                    triggerNanos = stoppedNanos
                                    queue.trySend(AsrMsg.Reset)
                                    queue.trySend(AsrMsg.Audio(downsampleTo8k(frame.preRoll)))
                                    val toTrigger = if (runStart > 0L) (detectedNanos - runStart) / 1_000_000 else -1L
                                    val toStop = (stoppedNanos - detectedNanos) / 1_000_000
                                    onTiming(
                                        "От начала речи до срабатывания " +
                                            (if (toTrigger >= 0) "$toTrigger мс" else "? мс") +
                                            ", остановка озвучки $toStop мс.",
                                    )
                                }
                            }
                        } else {
                            queue.trySend(AsrMsg.Audio(downsampleTo8k(frame.samples)))
                            val silenceMs = vad.trackSilence(frame.samples) * 1_000L / BargeInAudioCapture.SAMPLE_RATE
                            val elapsedMs = (System.nanoTime() - triggerNanos) / 1_000_000
                            if ((silenceMs >= END_SILENCE_MS && elapsedMs >= MIN_PHRASE_MS) || elapsedMs >= MAX_PHRASE_MS) {
                                val endNanos = System.nanoTime()
                                queue.close()
                                asrJob.join()
                                val phrase = recognizer.finish().trim()
                                onFinish((System.nanoTime() - endNanos) / 1_000_000)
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
                    queue.close()
                }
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
        /** Loudness gate looks at the loudest of the last 5 frames (100 ms). */
        private const val RMS_GATE_FRAMES = 5
        /** 15 quiet frames in a row (300 ms) restart speech detection. */
        private const val RESET_AFTER_QUIET_FRAMES = 15
        /** Pause that ends the user's phrase. */
        const val END_SILENCE_MS = 450L
        private const val MIN_PHRASE_MS = 400L
        private const val MAX_PHRASE_MS = 8_000L
    }
}
