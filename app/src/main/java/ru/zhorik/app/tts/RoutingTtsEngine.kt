package ru.zhorik.app.tts

import android.content.Context

/**
 * Выбирает, чем озвучивать: встроенными офлайн-голосами Piper или системным движком Android.
 * Для остального приложения это обычный [TtsEngine].
 */
class RoutingTtsEngine(context: Context) : TtsEngine {

    private val system = AndroidTtsEngine(context)
    private val piper = PiperTtsEngine(context)
    private var active: TtsEngine = system

    override suspend fun prepare(enginePackage: String?): String? {
        return if (enginePackage == PIPER_PACKAGE) {
            system.stop()
            active = piper
            piper.prepare(null)
        } else {
            piper.stop()
            active = system
            system.prepare(enginePackage)
        }
    }

    override suspend fun speak(text: String, speed: Float, voiceId: String?): String? =
        active.speak(text, speed, voiceId)

    /** Скачивает голос Piper, если его ещё нет. null — готов, иначе текст ошибки. */
    suspend fun downloadVoice(voiceId: String?, onProgress: (Long, Long) -> Unit): String? =
        piper.ensureVoice(voiceId, onProgress)

    /** Если прошлая озвучка Piper оборвалась падением приложения — текст с этапом обрыва (один раз). */
    fun crashReport(): String? = piper.takeCrashReport()

    override fun stop() {
        system.stop()
        piper.stop()
    }

    override fun availableVoices(): List<TtsVoice> = active.availableVoices()

    override fun installedEngines(): List<TtsEngineInfo> =
        listOf(TtsEngineInfo(PIPER_PACKAGE, "Жорик: офлайн-голоса (Piper)")) + system.installedEngines()

    override fun shutdown() {
        system.shutdown()
        piper.shutdown()
    }

    companion object {
        /** Не настоящий пакет Android: метка встроенного движка в настройках голоса. */
        const val PIPER_PACKAGE = "zhorik.piper"
    }
}
