package ru.zhorik.app.stt

import kotlinx.coroutines.flow.Flow

/** Движок распознавания речи. Конкретная реализация выбирается на этапе 3. */
interface SpeechRecognizerEngine {
    fun listen(): Flow<SttEvent>
    fun stop()
}

sealed interface SttEvent {
    data object Listening : SttEvent
    data class Partial(val text: String) : SttEvent
    data class Final(val text: String) : SttEvent
    data class Error(val message: String) : SttEvent
}
