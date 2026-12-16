package ru.zhorik.app.tts

/**
 * Движок озвучивания. Сейчас основной путь — системные движки Android (Google и любые другие,
 * установленные на телефоне). Новый тип движка подключается через этот же интерфейс.
 */
interface TtsEngine {
    /**
     * Готовит движок к работе. [enginePackage] = null — системный по умолчанию.
     * Возвращает null, если всё готово, иначе понятное сообщение об ошибке.
     */
    suspend fun prepare(enginePackage: String?): String?

    /**
     * Озвучивает текст и ждёт, пока он прозвучит. Возвращает null, если озвучено (или остановлено),
     * иначе сообщение об ошибке. Отмена корутины останавливает речь.
     */
    suspend fun speak(text: String, speed: Float, voiceId: String?): String?

    fun stop()

    /** Русские голоса подготовленного движка. */
    fun availableVoices(): List<TtsVoice>

    /** Все голосовые движки, установленные на телефоне. */
    fun installedEngines(): List<TtsEngineInfo>

    fun shutdown()
}

/** [isMale] = null означает «неизвестно»: Android не сообщает пол голоса. */
data class TtsVoice(
    val id: String,
    val name: String,
    val isMale: Boolean? = null,
    val needsInternet: Boolean = false,
)

data class TtsEngineInfo(val packageName: String, val label: String)
