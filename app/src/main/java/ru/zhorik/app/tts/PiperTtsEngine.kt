package ru.zhorik.app.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CancellationException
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
 * поэтому речь можно мгновенно остановить, а позднее подключить эхоподавление для перебивания.
 * Голос скачивается один раз (бесплатно), после этого работает без интернета.
 */
class PiperTtsEngine(context: Context) : TtsEngine {

    private val storage = PiperVoiceStorage(context)
    private val stageFile = File(context.applicationContext.filesDir, "piper-last-stage.txt")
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

    /**
     * Если прошлая озвучка оборвалась и приложение закрылось, возвращает этап, на котором это случилось.
     * Сообщает об этом один раз.
     */
    fun takeCrashReport(): String? {
        val stage = runCatching { stageFile.readText() }.getOrNull() ?: return null
        if (stage == STAGE_DONE) return null
        runCatching { stageFile.delete() }
        return "Прошлая озвучка Piper оборвалась, приложение закрылось. Этап обрыва: «$stage»."
    }

    private fun mark(stage: String) {
        runCatching { stageFile.writeText(stage) }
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

        var track: AudioTrack? = null
        try {
            mark("загрузка голоса в память")
            val engine = load(voice)
            mark("голос загружен, создаю динамик")
            val sampleRate = engine.sampleRate()
            val t = createTrack(sampleRate)
            track = t
            currentTrack = t
            t.play()
            mark("синтез первой фразы")

            // ВАЖНО: библиотека вызывает обратный вызов из нативного кода по имени метода invoke([F)Integer.
            // Современный Kotlin/D8 превращает обычную лямбду в класс без такого метода, и приложение
            // вылетает с NoSuchMethodError. Поэтому здесь явный объект, а не лямбда.
            val sink = AudioSink(t, { alive() }) {
                VoiceTimings.firstSoundNanos = System.nanoTime()
                mark("звук пошёл в динамик")
            }
            for (chunk in chunks) {
                if (!alive()) break
                engine.generateWithCallback(text = chunk, sid = 0, speed = speed, callback = sink)
            }
            // Ждём, пока доиграет то, что уже отправлено в динамик.
            val deadline = System.currentTimeMillis() + sink.written * 1000L / sampleRate + 2_000L
            while (alive() && t.playbackHeadPosition.toLong() < sink.written && System.currentTimeMillis() < deadline) {
                delay(30)
            }
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return "Голос «${voice.title}» не запустился. Выберите другой голос или системный движок. (${e.javaClass.simpleName}: ${e.message})"
        } finally {
            currentTrack = null
            track?.let { runCatching { it.pause(); it.flush(); it.release() } }
            mark(STAGE_DONE)
        }
    }

    /** Принимает кусочки звука от библиотеки синтеза и отдаёт их в динамик. Возвращает 1 — продолжать, 0 — стоп. */
    private class AudioSink(
        private val track: AudioTrack,
        private val alive: () -> Boolean,
        private val onFirstSound: () -> Unit,
    ) : (FloatArray) -> Int {
        @Volatile var written = 0L
        private var first = true

        override fun invoke(samples: FloatArray): Int {
            if (!alive()) return 0
            if (first) {
                first = false
                onFirstSound()
            }
            track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            written += samples.size
            return 1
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
        // Буфер на ~2 секунды, чтобы запись не зависала при остановке.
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

    private companion object {
        const val STAGE_DONE = "готово"
    }
}
