package ru.zhorik.app.stt

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Проверяет эффекты именно на AudioRecord-сессии приложения.
 *
 * Это диагностическая проверка, а не утверждение, что перебивание уже работает:
 * рабочий режим должен повторно проверить эффекты на своей непрерывной записи.
 */
object BargeInAudioProbe {
    suspend fun inspect(): Result = withContext(Dispatchers.IO) {
        val sampleRate = 16_000
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            return@withContext Result(false, false, "Телефон не поддержал тестовый формат записи.")
        }

        var recorder: AudioRecord? = null
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, sampleRate),
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                return@withContext Result(false, false, "Не удалось открыть микрофон для проверки.")
            }

            val sessionId = recorder.audioSessionId
            val aecAvailable = AcousticEchoCanceler.isAvailable()
            val nsAvailable = NoiseSuppressor.isAvailable()
            aec = if (aecAvailable) AcousticEchoCanceler.create(sessionId) else null
            ns = if (nsAvailable) NoiseSuppressor.create(sessionId) else null

            val aecEnabled = runCatching {
                aec?.enabled = true
                aec?.enabled == true
            }.getOrDefault(false)
            val nsEnabled = runCatching {
                ns?.enabled = true
                ns?.enabled == true
            }.getOrDefault(false)

            val message = when {
                aecEnabled && nsEnabled -> "AEC и шумоподавление включаются на тестовой аудиосессии. Само перебивание пока не активно."
                aecEnabled -> "AEC включается; шумоподавление недоступно. Само перебивание пока не активно."
                else -> "Надёжное эхоподавление не подтверждено. Автоматическое перебивание будет выключено."
            }
            Result(aecEnabled, nsEnabled, message)
        } catch (e: Throwable) {
            Result(false, false, "Проверка аудиоэффектов не удалась: ${e.javaClass.simpleName}.")
        } finally {
            runCatching { ns?.release() }
            runCatching { aec?.release() }
            runCatching { recorder?.release() }
        }
    }

    data class Result(
        val acousticEchoCancelerEnabled: Boolean,
        val noiseSuppressorEnabled: Boolean,
        val message: String,
    )
}
