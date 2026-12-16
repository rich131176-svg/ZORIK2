package ru.zhorik.app.tts

/** Метки времени для диагностики задержки ответа. Здесь только время, никаких персональных данных. */
object VoiceTimings {
    /** System.nanoTime() момента, когда Piper отдал первый звук в динамик; 0 — ещё не было. */
    @Volatile
    var firstSoundNanos: Long = 0L
}
