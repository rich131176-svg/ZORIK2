package ru.zhorik.app.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Офлайн-озвучка голосами Piper через sherpa-onnx. Звук играет само приложение (AudioTrack),
 * поэтому речь можно мгновенно остановить, а позже подключить эхоподавление для перебивания.
 * Голос скачивается один раз (бесплатно), после этого работает без интернета.
 */
class PiperTtsEngine(context: Context) : TtsEngine {

    private val storage = PiperVoiceStorage(context)
    private val lock = Mutex()

    private var tts: OfflineTts? = null
    private var loadedVoice: PiperVoice? = null

    @Volatile private var stopRequested = false
    @Volatile private var currentTrack: AudioTrack? = null

    override suspend fun prepare(enginePackage: String?): String? = null

    /** Скачивает голос, если его ещё нет. null — голос готов, иначе текст ошибки. */
    suspend fun ensureVoice(voiceId: String?, onProgress: (Long, Long) -> Unit): String? {
        val voice = PiperVoice.byId(voiceId)
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext().job
                storage.install(voice, { job.isActive }, onProgress)
            }
        }
    }

    override suspend fun speak(text: String, speed: Float, voiceId: String?): String? {
        val voice = PiperVoice.byId(voiceId)
        val chunks = SpeechText.split(SpeechText.clean(text))
        if (chunks.isEmpty()) return null
        return lock.withLock {
            stopRequested = false
            withContext(Dispatchers.IO) { speakLocked(voice, chunks, speed.coerceIn(0.5f, 2.0f)) }
        }
    }

    private suspend fun speakLocked(voice: PiperVoice, chunks: List<String>, speed: Float): String? {
        val job = currentCoroutineContext().job
        fun alive() = job.isActive && !stopRequested

        storage.install(voice, { alive() })?.let { return if (stopRequested) null else it }
        if (!alive()) return null

        val engine = try {
            load(voice)
        } catch (e: Throwable) {
            return "Не удалось запустить голос «${voice.title}». Выберите другой голос или системный движок. (${e.javaClass.simpleName}: ${e.message})"
        }

        val sampleRate = engine.sampleRate()
        if (sampleRate <= 0) {
            return "Голос «${voice.title}» вернул неверную частоту аудио ($sampleRate Гц)."
        }

        var track: AudioTrack? = null
        var written = 0L
        try {
            // Создание AudioTrack тоже может завершиться исключением на конкретном устройстве.
            track = createTrack(sampleRate)
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                return "Не удалось инициализировать аудиоканал для голоса «${voice.title}»."
            }
            currentTrack = track
            track.play()

            for (chunk in chunks) {
                if (!alive()) break
                engine.generateWithCallback(text = chunk, sid = 0, speed = speed) { samples ->
                    if (!alive()) {
                        0
                    } else {
                        val audioTrack = currentTrack
                        if (audioTrack == null) {
                            0
                        } else {
                            val result = audioTrack.write(
                                samples, 0, samples.size, AudioTrack.WRITE_BLOCKING,
                            )
                            if (result < 0) {
                                throw IllegalStateException("AudioTrack.write вернул код $result")
                            }
                            if (result > 0) written += result
                            if (result == samples.size) 1 else 0
                        }
                    }
                }
            }

            // Ждём, пока доиграет то, что уже отправлено в динамик.
            val deadline = System.currentTimeMillis() + written * 1000L / sampleRate + 2_000L
            while (alive() && track.playbackHeadPosition.toLong() < written && System.currentTimeMillis() < deadline) {
                delay(30)
            }
            return null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            return "Ошибка при озвучивании голосом «${voice.title}». Переключитесь на системный голос. (${e.javaClass.simpleName}: ${e.message})"
        } finally {
            currentTrack = null
            track?.let { audioTrack ->
                runCatching { audioTrack.pause(); audioTrack.flush(); audioTrack.release() }
            }
        }
    }

    private fun load(voice: PiperVoice): OfflineTts {
        tts?.takeIf { loadedVoice == voice }?.let { return it }
        tts?.release()
        tts = null
        loadedVoice = null
        val dir = storage.dir(voice)
        val model = storage.modelFile(voice) ?: error("нет файла модели")
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = model.absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    dataDir = File(dir, "espeak-ng-data").absolutePath,
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        val created = OfflineTts(config = config)
        tts = created
        loadedVoice = voice
        return created
    }

    private fun createTrack(sampleRate: Int): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        if (minBuffer <= 0) {
            error("Android не смог рассчитать буфер AudioTrack (код $minBuffer, частота $sampleRate Гц).")
        }
        // PCM_FLOAT: 4 байта на моно-сэмпл. Буфер примерно на 2 секунды.
        val buffer = maxOf(minBuffer, sampleRate * 4 * 2)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(buffer)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    override fun stop() {
        stopRequested = true
        runCatching { currentTrack?.let { it.pause(); it.flush() } }
    }

    override fun availableVoices(): List<TtsVoice> = PiperVoice.entries.map {
        val installed = storage.isInstalled(it)
        TtsVoice(
            id = it.id,
            name = if (installed) it.title else "${it.title} (не скачан)",
            isMale = true,
            needsInternet = !installed,
        )
    }

    override fun installedEngines(): List<TtsEngineInfo> = emptyList()

    override fun shutdown() {
        stop()
        tts?.release()
        tts = null
        loadedVoice = null
    }
}
