package ru.zhorik.app.stt

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Непрерывный захват микрофона для будущего barge-in.
 *
 * AEC обязателен: при отсутствии или невозможности включения запись сразу
 * закрывается. Никаких обещаний эхоподавления по одному флагу isAvailable().
 */
class BargeInAudioCapture(
    private val sampleRate: Int = SAMPLE_RATE,
    private val preRollMs: Int = PRE_ROLL_MS,
    private val onFrame: suspend (Frame) -> Unit,
) {
    data class Frame(
        val samples: FloatArray,
        /** Последние 500 мс до текущего блока, включая его. */
        val preRoll: FloatArray,
        val rms: Float,
        val aecEnabled: Boolean,
        val noiseSuppressorEnabled: Boolean,
    )

    suspend fun run() = withContext(Dispatchers.IO) {
        require(sampleRate == SAMPLE_RATE) { "Barge-in capture currently requires 16 kHz audio." }
        check(AcousticEchoCanceler.isAvailable()) { "Acoustic Echo Canceler is unavailable." }

        val minBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBytes > 0) { "Unsupported microphone format." }

        val frameSamples = sampleRate / 50 // 20 ms
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBytes, frameSamples * 2 * 4),
        )
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Cannot initialize microphone." }
            aec = AcousticEchoCanceler.create(recorder.audioSessionId)
            check(aec != null) { "Cannot create Acoustic Echo Canceler." }
            aec.enabled = true
            check(aec.enabled) { "Acoustic Echo Canceler did not enable." }

            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(recorder.audioSessionId)
                runCatching { ns?.enabled = true }
            }

            val ring = FloatArray(sampleRate * preRollMs / 1000)
            var writeIndex = 0
            var stored = 0
            val pcm = ShortArray(frameSamples)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Microphone did not start recording."
            }

            while (currentCoroutineContext().isActive) {
                val count = recorder.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                check(count > 0) { "Microphone read failed: $count" }
                val samples = FloatArray(count)
                for (i in 0 until count) {
                    val value = pcm[i] / 32768.0f
                    samples[i] = value
                    ring[writeIndex] = value
                    writeIndex = (writeIndex + 1) % ring.size
                    stored = minOf(stored + 1, ring.size)
                }

                val preRoll = FloatArray(stored)
                val start = (writeIndex - stored + ring.size) % ring.size
                for (i in 0 until stored) preRoll[i] = ring[(start + i) % ring.size]

                onFrame(
                    Frame(
                        samples = samples,
                        preRoll = preRoll,
                        rms = sqrt(samples.sumOf { (it * it).toDouble() } / samples.size.coerceAtLeast(1)).toFloat(),
                        aecEnabled = aec.enabled,
                        noiseSuppressorEnabled = ns?.enabled == true,
                    ),
                )
            }
        } finally {
            runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
            runCatching { ns?.release() }
            runCatching { aec?.release() }
            recorder.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val PRE_ROLL_MS = 500
    }
}
