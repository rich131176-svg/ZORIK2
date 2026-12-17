package ru.zhorik.app.stt

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Распознавание речи через системную службу Android (на большинстве телефонов это Google).
 *
 * Важно: [listen] нужно собирать из главного потока (из viewModelScope это так),
 * потому что SpeechRecognizer работает только в нём.
 * Один вызов [listen] = одна фраза: после результата или ошибки поток закрывается.
 */
class AndroidSpeechEngine(private val context: Context) : SpeechRecognizerEngine {

    private var recognizer: SpeechRecognizer? = null

    override fun listen(): Flow<SttEvent> = callbackFlow {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            trySend(
                SttEvent.Error(
                    "На телефоне не найдена служба распознавания речи. " +
                        "Проверьте, что приложение Google установлено и включено.",
                ),
            )
            close()
            return@callbackFlow
        }

        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        var finished = false

        fun finish(event: SttEvent) {
            if (finished) return
            finished = true
            trySend(event)
            close()
        }

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                trySend(SttEvent.Listening)
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                if (finished) return
                val text = firstResult(partialResults)
                if (text.isNotEmpty()) trySend(SttEvent.Partial(text))
            }

            override fun onResults(results: Bundle?) {
                val text = firstResult(results)
                if (text.isEmpty()) finish(SttEvent.Error(describeError(SpeechRecognizer.ERROR_NO_MATCH)))
                else finish(SttEvent.Final(text))
            }

            override fun onError(error: Int) {
                finish(SttEvent.Error(describeError(error)))
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // Укорачиваем ожидание тишины после фразы: стандартные 2–2,5 секунды
            // заметно тормозят короткие команды и подтверждения «да/нет».
            // Это подсказки системной службе: она вправе их игнорировать.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        }
        sr.startListening(intent)

        awaitClose {
            sr.destroy()
            if (recognizer === sr) recognizer = null
        }
    }

    /** Просит службу закончить слушать и выдать то, что уже услышано. */
    override fun stop() {
        recognizer?.stopListening()
    }

    private fun firstResult(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    private fun describeError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не расслышал. Нажмите на микрофон и скажите ещё раз."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Нет связи с сервисом распознавания. Проверьте интернет."
        SpeechRecognizer.ERROR_AUDIO -> "Не удалось получить звук с микрофона. Возможно, он занят другим приложением."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет разрешения на микрофон. Включите его в настройках приложения."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Служба распознавания занята. Подождите секунду и попробуйте снова."
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Сервис распознавания временно не отвечает. Попробуйте позже."
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Слишком много запросов к распознаванию. Подождите немного."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Русский язык сейчас недоступен для распознавания на этом телефоне."
        else -> "Ошибка распознавания речи (код $code)."
    }
}
