package ru.zhorik.app.tts

import android.content.Context

data class VoiceSettings(
    /** Пакет голосового движка; null — системный по умолчанию. */
    val enginePackage: String? = null,
    /** Имя голоса; null — выбрать автоматически. */
    val voiceId: String? = null,
    val speed: Float = 1.0f,
    /** Озвучивать все ответы, а не только на голосовые вопросы. */
    val speakAllReplies: Boolean = false,
    /** После озвученного ответа на голосовой вопрос снова слушать. */
    val keepListening: Boolean = true,
)

/** Настройки голоса. Секретов тут нет, поэтому обычные SharedPreferences. */
class VoiceSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("voice_settings", Context.MODE_PRIVATE)

    fun load() = VoiceSettings(
        enginePackage = prefs.getString("engine", null),
        voiceId = prefs.getString("voice", null),
        speed = prefs.getFloat("speed", 1.0f).coerceIn(0.5f, 2.0f),
        speakAllReplies = prefs.getBoolean("speak_all", false),
        keepListening = prefs.getBoolean("keep_listening", true),
    )

    fun save(s: VoiceSettings) {
        prefs.edit()
            .putString("engine", s.enginePackage)
            .putString("voice", s.voiceId)
            .putFloat("speed", s.speed)
            .putBoolean("speak_all", s.speakAllReplies)
            .putBoolean("keep_listening", s.keepListening)
            .apply()
    }
}
