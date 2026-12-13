package ru.zhorik.app.tts

/** Движок озвучивания. Системный TTS Android будет резервным вариантом. */
interface TtsEngine {
    suspend fun speak(text: String, speed: Float)
    fun stop()
    fun availableVoices(): List<TtsVoice>
}

data class TtsVoice(val id: String, val name: String, val isMale: Boolean)
