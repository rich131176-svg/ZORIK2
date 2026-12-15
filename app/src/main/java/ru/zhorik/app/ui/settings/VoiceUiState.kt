package ru.zhorik.app.ui.settings

import ru.zhorik.app.tts.TtsEngineInfo
import ru.zhorik.app.tts.TtsVoice
import ru.zhorik.app.tts.VoiceSettings

data class VoiceUiState(
    val settings: VoiceSettings = VoiceSettings(),
    val engines: List<TtsEngineInfo> = emptyList(),
    val voices: List<TtsVoice> = emptyList(),
    val loading: Boolean = false,
    val message: String? = null,
    val bargeInStatus: String = "Проверка эхоподавления ещё не выполнялась.",
    val bargeInModelsStatus: String = "Офлайн-модели перебивания ещё не загружены.",
    val bargeInModelsLoading: Boolean = false,
)

data class VoiceActions(
    val onEngine: (String?) -> Unit,
    val onVoice: (String?) -> Unit,
    val onSpeed: (Float) -> Unit,
    val onSpeakAll: (Boolean) -> Unit,
    val onKeepListening: (Boolean) -> Unit,
    val onTest: () -> Unit,
    val onDownloadBargeInModels: () -> Unit,
)
