package ru.zhorik.app.ui.chat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.zhorik.app.ai.AiProvider
import ru.zhorik.app.ai.AiResult
import ru.zhorik.app.ai.ChatMessage
import ru.zhorik.app.ai.Role
import ru.zhorik.app.ai.gigachat.GigaChatProvider
import ru.zhorik.app.ai.gigachat.GigaChatTls
import ru.zhorik.app.memory.ConversationEntity
import ru.zhorik.app.memory.MessageEntity
import ru.zhorik.app.memory.ROLE_ASSISTANT
import ru.zhorik.app.memory.ROLE_USER
import ru.zhorik.app.memory.ZhorikDatabase
import ru.zhorik.app.security.SecretStore
import ru.zhorik.app.stt.AndroidSpeechEngine
import ru.zhorik.app.stt.SpeechRecognizerEngine
import ru.zhorik.app.stt.SttEvent

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    data class UiState(
        val sending: Boolean = false,
        val error: String? = null,
        val canRetry: Boolean = false,
        val hasKey: Boolean = false,
        val certCount: Int = 0,
        val checking: Boolean = false,
        val settingsMessage: String? = null,
        val listening: Boolean = false,
        val partialText: String = "",
    )

    private val secrets = SecretStore(app)
    private val dao = ZhorikDatabase.get(app).chatDao()
    private val gigaChat = GigaChatProvider(
        keyProvider = { secrets.load(KEY_NAME) },
        socketFactoryProvider = { GigaChatTls.socketFactory(app) },
    )
    private val provider: AiProvider = gigaChat
    private val stt: SpeechRecognizerEngine = AndroidSpeechEngine(app)
    private var voiceJob: Job? = null

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _conversationId = MutableStateFlow<Long?>(null)
    val conversationId: StateFlow<Long?> = _conversationId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = _conversationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.messages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val conversations: StateFlow<List<ConversationEntity>> = dao.conversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        _ui.update { it.copy(hasKey = secrets.has(KEY_NAME), certCount = GigaChatTls.bundledCertCount(app)) }
        viewModelScope.launch {
            dao.latestConversationId()?.let { _conversationId.value = it }
        }
    }

    fun send(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || _ui.value.sending) return
        _ui.update { it.copy(sending = true, error = null, canRetry = false) }
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val id = _conversationId.value ?: dao.insertConversation(
                    ConversationEntity(title = clean.take(40), createdAt = now, updatedAt = now),
                ).also { _conversationId.value = it }
                dao.insertMessage(MessageEntity(conversationId = id, role = ROLE_USER, text = clean, createdAt = now))
                requestReply(id)
            } finally {
                _ui.update { it.copy(sending = false) }
            }
        }
    }

    /**
     * Кнопка микрофона: первое нажатие начинает слушать, повторное во время прослушивания
     * просит закончить и выдать услышанное. Распознанная фраза уходит в чат один раз.
     */
    fun toggleVoice() {
        if (voiceJob?.isActive == true) {
            stt.stop()
            return
        }
        if (_ui.value.sending) return
        _ui.update { it.copy(error = null, canRetry = false, partialText = "") }
        voiceJob = viewModelScope.launch {
            try {
                stt.listen().collect { event ->
                    when (event) {
                        SttEvent.Listening -> _ui.update { it.copy(listening = true) }
                        is SttEvent.Partial -> _ui.update { it.copy(partialText = event.text) }
                        is SttEvent.Final -> send(event.text)
                        is SttEvent.Error -> _ui.update { it.copy(error = event.message, canRetry = false) }
                    }
                }
            } finally {
                _ui.update { it.copy(listening = false, partialText = "") }
            }
        }
    }

    /** Полностью прерывает прослушивание (например, когда приложение ушло в фон). */
    fun cancelVoice() {
        voiceJob?.cancel()
    }

    fun reportMicDenied(permanent: Boolean) {
        val message = if (permanent) {
            "Доступ к микрофону запрещён. Включите его: Настройки телефона → Приложения → Жорик → Разрешения → Микрофон."
        } else {
            "Без разрешения на микрофон голосовой ввод не работает. Нажмите на микрофон ещё раз и разрешите доступ."
        }
        _ui.update { it.copy(error = message, canRetry = false) }
    }

    fun retry() {
        val id = _conversationId.value ?: return
        if (_ui.value.sending) return
        _ui.update { it.copy(sending = true, error = null, canRetry = false) }
        viewModelScope.launch {
            try {
                requestReply(id)
            } finally {
                _ui.update { it.copy(sending = false) }
            }
        }
    }

    private suspend fun requestReply(conversationId: Long) {
        val history = buildHistory(dao.messagesOnce(conversationId))
        when (val result = provider.reply(history)) {
            is AiResult.Success -> {
                val now = System.currentTimeMillis()
                dao.insertMessage(
                    MessageEntity(conversationId = conversationId, role = ROLE_ASSISTANT, text = result.text, createdAt = now),
                )
                dao.touch(conversationId, now)
            }
            is AiResult.Failure -> _ui.update { it.copy(error = result.message, canRetry = true) }
        }
    }

    /** Последние сообщения в пределах приблизительного лимита символов, чтобы не переполнить окно модели. */
    private fun buildHistory(rows: List<MessageEntity>): List<ChatMessage> {
        val kept = ArrayDeque<ChatMessage>()
        var total = 0
        for (row in rows.asReversed()) {
            total += row.text.length
            if (kept.isNotEmpty() && total > MAX_HISTORY_CHARS) break
            val role = if (row.role == ROLE_USER) Role.USER else Role.ASSISTANT
            kept.addFirst(ChatMessage(role, row.text))
        }
        kept.addFirst(ChatMessage(Role.SYSTEM, SYSTEM_PROMPT))
        return kept.toList()
    }

    fun newChat() {
        _conversationId.value = null
        _ui.update { it.copy(error = null, canRetry = false) }
    }

    fun openConversation(id: Long) {
        _conversationId.value = id
        _ui.update { it.copy(error = null, canRetry = false) }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            if (_conversationId.value == id) _conversationId.value = null
            dao.deleteConversation(id)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            _conversationId.value = null
            dao.deleteAll()
        }
    }

    fun dismissError() {
        _ui.update { it.copy(error = null, canRetry = false) }
    }

    fun saveKey(raw: String) {
        var key = raw.trim()
        if (key.startsWith("Basic ", ignoreCase = true)) key = key.substring(6)
        key = key.filterNot { it.isWhitespace() }
        if (key.isEmpty()) {
            _ui.update { it.copy(settingsMessage = "Поле пустое: вставьте ключ авторизации.") }
            return
        }
        try {
            secrets.save(KEY_NAME, key)
            _ui.update { it.copy(hasKey = true, settingsMessage = "Ключ сохранён в защищённом хранилище.") }
        } catch (e: Exception) {
            _ui.update { it.copy(settingsMessage = "Не удалось сохранить ключ: хранилище Android недоступно.") }
        }
    }

    fun deleteKey() {
        secrets.delete(KEY_NAME)
        _ui.update { it.copy(hasKey = false, settingsMessage = "Ключ удалён.") }
    }

    fun checkConnection() {
        if (_ui.value.checking) return
        _ui.update { it.copy(checking = true, settingsMessage = null) }
        viewModelScope.launch {
            val message = when (val result = gigaChat.checkAuth()) {
                is AiResult.Success -> "Подключение работает: токен доступа получен."
                is AiResult.Failure -> result.message
            }
            _ui.update { it.copy(checking = false, settingsMessage = message) }
        }
    }

    private companion object {
        const val KEY_NAME = "gigachat_auth_key"
        const val MAX_HISTORY_CHARS = 24_000
        const val SYSTEM_PROMPT = "Ты — Жорик, личный голосовой помощник. Отвечай по-русски, по делу и без лишней воды. Если не знаешь ответа, честно скажи об этом."
    }
}
