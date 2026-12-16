package ru.zhorik.app.tts

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Озвучка через системную службу синтеза речи Android. Работает с любым установленным движком:
 * Google, а также сторонними (их ставят как обычные приложения).
 * Вызывать из главного потока (из viewModelScope это так).
 */
class AndroidTtsEngine(private val context: Context) : TtsEngine {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var currentEngine: String? = null
    private val prepareLock = Mutex()
    private var counter = 0

    @Volatile private var pending: CompletableDeferred<String?>? = null
    @Volatile private var lastUtteranceId: String? = null

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}

        override fun onDone(utteranceId: String?) {
            if (utteranceId != null && utteranceId == lastUtteranceId) pending?.complete(null)
        }

        @Deprecated("Deprecated in Java")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            pending?.complete(PLAYBACK_ERROR)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            pending?.complete(PLAYBACK_ERROR)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (utteranceId != null && utteranceId == lastUtteranceId) pending?.complete(null)
        }
    }

    override suspend fun prepare(enginePackage: String?): String? = prepareLock.withLock {
        if (ready && tts != null && currentEngine == enginePackage) return@withLock null
        release()

        var created: TextToSpeech? = null
        val status = suspendCancellableCoroutine<Int> { cont ->
            val onInit = TextToSpeech.OnInitListener { s -> if (cont.isActive) cont.resume(s) }
            created = if (enginePackage == null) {
                TextToSpeech(context, onInit)
            } else {
                TextToSpeech(context, onInit, enginePackage)
            }
            cont.invokeOnCancellation { created?.shutdown() }
        }
        val engine = created
        if (status != TextToSpeech.SUCCESS || engine == null) {
            engine?.shutdown()
            return@withLock "Голосовой движок не запустился. Проверьте, что он установлен и включён: " +
                "настройки телефона → Язык и ввод → Синтез речи."
        }

        val lang = engine.setLanguage(Locale.forLanguageTag("ru-RU"))
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.shutdown()
            return@withLock "В этом движке нет русского языка или не скачаны его данные. " +
                "Откройте настройки синтеза речи на телефоне и скачайте русский голос."
        }
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(listener)
        tts = engine
        ready = true
        currentEngine = enginePackage
        null
    }

    override suspend fun speak(text: String, speed: Float, voiceId: String?): String? {
        val engine = tts?.takeIf { ready }
            ?: return "Озвучка не готова. Откройте «Настройки» → «Голос Жорика»."
        val chunks = SpeechText.split(SpeechText.clean(text))
        if (chunks.isEmpty()) return null

        engine.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
        if (voiceId != null) {
            val voice = runCatching { engine.voices?.firstOrNull { it.name == voiceId } }.getOrNull()
            if (voice != null) engine.setVoice(voice)
        }

        val done = CompletableDeferred<String?>()
        val prefix = "zh${counter++}"
        pending = done
        lastUtteranceId = "$prefix-${chunks.lastIndex}"
        for ((i, chunk) in chunks.withIndex()) {
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (engine.speak(chunk, mode, null, "$prefix-$i") == TextToSpeech.ERROR) {
                engine.stop()
                pending = null
                return "Не удалось запустить озвучку."
            }
        }
        return try {
            val problem = done.await()
            if (problem != null) engine.stop()
            problem
        } catch (e: CancellationException) {
            engine.stop()
            throw e
        } finally {
            if (pending === done) pending = null
        }
    }

    override fun stop() {
        tts?.stop()
        pending?.complete(null)
    }

    override fun availableVoices(): List<TtsVoice> {
        val engine = tts?.takeIf { ready } ?: return emptyList()
        return try {
            engine.voices.orEmpty()
                .filter { it.locale.language == "ru" }
                .sortedBy { it.name }
                .map {
                    TtsVoice(
                        id = it.name,
                        name = it.name,
                        isMale = null,
                        needsInternet = it.isNetworkConnectionRequired,
                    )
                }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override fun installedEngines(): List<TtsEngineInfo> {
        val pm = context.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        @Suppress("DEPRECATION")
        val services = pm.queryIntentServices(intent, 0)
        return services
            .mapNotNull { info ->
                val pkg = info.serviceInfo?.packageName ?: return@mapNotNull null
                TtsEngineInfo(pkg, info.loadLabel(pm)?.toString() ?: pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
    }

    override fun shutdown() {
        release()
    }

    private fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        currentEngine = null
    }

    private companion object {
        const val PLAYBACK_ERROR = "Ошибка при озвучивании ответа. Попробуйте другой голос или движок в настройках."
    }
}
