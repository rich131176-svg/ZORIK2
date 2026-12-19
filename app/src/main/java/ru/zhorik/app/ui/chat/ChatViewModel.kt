package ru.zhorik.app.ui.chat

import android.app.Application
import android.Manifest
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.zhorik.app.ai.AiProvider
import ru.zhorik.app.ai.AiResult
import ru.zhorik.app.ai.ChatMessage
import ru.zhorik.app.ai.Role
import ru.zhorik.app.ai.gigachat.GigaChatProvider
import ru.zhorik.app.ai.gigachat.GigaChatTls
import ru.zhorik.app.device.PhoneActions
import ru.zhorik.app.device.CallTarget
import ru.zhorik.app.device.PhoneCommandParser
import ru.zhorik.app.diagnostics.CrashLog
import ru.zhorik.app.memory.ConversationEntity
import ru.zhorik.app.memory.MessageEntity
import ru.zhorik.app.memory.ROLE_ASSISTANT
import ru.zhorik.app.memory.ROLE_USER
import ru.zhorik.app.memory.ZhorikDatabase
import ru.zhorik.app.search.TavilySearch
import ru.zhorik.app.search.ProxyConfig
import ru.zhorik.app.security.SecretStore
import ru.zhorik.app.stt.AndroidSpeechEngine
import ru.zhorik.app.stt.BargeInAudioProbe
import ru.zhorik.app.stt.BargeInController
import ru.zhorik.app.stt.BargeInModelStorage
import ru.zhorik.app.stt.SpeechRecognizerEngine
import ru.zhorik.app.stt.SttEvent
import ru.zhorik.app.tts.RoutingTtsEngine
import ru.zhorik.app.tts.VoiceSettings
import ru.zhorik.app.tts.VoiceSettingsStore
import ru.zhorik.app.tts.VoiceTimings
import ru.zhorik.app.ui.settings.TAVILY_KEY_NAME
import ru.zhorik.app.ui.settings.TAVILY_PROXY_URL_NAME
import ru.zhorik.app.ui.settings.TAVILY_PROXY_TOKEN_NAME
import ru.zhorik.app.ui.settings.VoiceUiState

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
        val speaking: Boolean = false,
        val callPermissionRequested: Boolean = false,
    )

    private class TtsPrep(val ready: Boolean, val message: String?)

    private val secrets = SecretStore(app)
    private val dao = ZhorikDatabase.get(app).chatDao()
    private val gigaChat = GigaChatProvider(
        keyProvider = { secrets.load(KEY_NAME) },
        socketFactoryProvider = { GigaChatTls.socketFactory(app) },
        webSearch = TavilySearch(
            keyProvider = { secrets.load(TAVILY_KEY_NAME) },
            proxyConfigProvider = {
                val url = secrets.load(TAVILY_PROXY_URL_NAME).orEmpty()
                val token = secrets.load(TAVILY_PROXY_TOKEN_NAME).orEmpty()
                if (url.isBlank() && token.isBlank()) null else ProxyConfig(url, token)
            },
        ),
    )
    private val provider: AiProvider = gigaChat
    private val phone = PhoneActions(app)
    private var pendingCall: CallTarget? = null
    private val stt: SpeechRecognizerEngine = AndroidSpeechEngine(app)
    private val tts = RoutingTtsEngine(app)
    private val voiceStore = VoiceSettingsStore(app)
    private val bargeInModelStorage = BargeInModelStorage(app)
    private val bargeInController = BargeInController(app, bargeInModelStorage)
    @Volatile private var currentTtsText: String = ""
    @Volatile private var bargeInTriggered: Boolean = false
    private var voiceJob: Job? = null
    private var speakJob: Job? = null
    private var optionsJob: Job? = null
    private var downloadJob: Job? = null
    private var audioProbeJob: Job? = null
    private var bargeInModelsJob: Job? = null
    private var bargeInJob: Job? = null
    private var soundWatchJob: Job? = null

    // Замер задержки (только диагностика, на работу не влияет).
    private var timingDetect: String? = null
    private var timingFinishMs: Long = -1
    private var timingReplyMs: Long = -1
    private var timingSoundMs: Long = -1
    private var timingAi: String? = null
    private var timingPending: Boolean = false
    private var timingSoundPending: Boolean = false

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _voiceUi = MutableStateFlow(VoiceUiState(settings = voiceStore.load()))
    val voiceUi: StateFlow<VoiceUiState> = _voiceUi.asStateFlow()

    private val _conversationId = MutableStateFlow<Long?>(null)
    val conversationId: StateFlow<Long?> = _conversationId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = _conversationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.messages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val conversations: StateFlow<List<ConversationEntity>> = dao.conversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        CrashLog.install(app)
        // Если прошлый запуск упал, показываем причину прямо на главном экране.
        val crash = listOfNotNull(CrashLog.takeReport(app), tts.crashReport()).joinToString("\n").ifEmpty { null }
        _ui.update {
            it.copy(
                hasKey = secrets.has(KEY_NAME),
                certCount = GigaChatTls.bundledCertCount(app),
                error = crash,
            )
        }
        viewModelScope.launch {
            dao.latestConversationId()?.let { _conversationId.value = it }
        }
    }

    /** [fromVoice] = true, если вопрос произнесён голосом: тогда ответ озвучивается. */
    fun send(text: String, fromVoice: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty() || _ui.value.sending) return
        if (pendingCall != null) {
            handleCallConfirmation(clean)
            return
        }
        stopSpeaking()
        val timed = timingPending
        timingPending = false
        _ui.update { it.copy(sending = true, error = null, canRetry = false) }
        viewModelScope.launch {
            var reply: String? = null
            var leftApp = false
            var forceCallListen = false
            var usedAi = false
            val replyStartNanos = System.nanoTime()
            try {
                val now = System.currentTimeMillis()
                val id = _conversationId.value ?: dao.insertConversation(
                    ConversationEntity(title = clean.take(40), createdAt = now, updatedAt = now),
                ).also { _conversationId.value = it }
                dao.insertMessage(MessageEntity(conversationId = id, role = ROLE_USER, text = clean, createdAt = now))
                // Команды телефона выполняются на месте, без обращения к ИИ.
                val callCommand = PhoneCommandParser.parse(clean) as? ru.zhorik.app.device.PhoneCommand.Call
                if (callCommand != null) {
                    // Чтение телефонной книги через ContentResolver не должно блокировать UI-поток.
                    val resolved = withContext(Dispatchers.IO) { phone.resolveCall(callCommand.name) }
                    val target = resolved.first
                    val error = resolved.second
                    if (target != null) {
                        pendingCall = target
                        reply = "Звоню " + target.contact + "?"
                        forceCallListen = true
                        saveReply(id, reply!!)
                    } else if (error != null) {
                        reply = error.text
                        leftApp = error.leavesApp
                        saveReply(id, reply!!)
                    }
                } else {
                    val command = phone.handle(clean)
                    if (command != null) {
                        saveReply(id, command.text)
                        leftApp = command.leavesApp
                        reply = command.text
                    } else {
                        usedAi = true
                        reply = requestReply(id)
                    }
                }
            } finally {
                _ui.update { it.copy(sending = false) }
            }
            timingReplyMs = (System.nanoTime() - replyStartNanos) / 1_000_000
            timingAi = if (usedAi) gigaChat.lastTiming else null
            if (!timed) {
                timingFinishMs = -1
                timingSoundMs = -1
            }
            if (timed && reply != null) timingSoundPending = true
            publishTiming()
            if (reply != null && !leftApp && (fromVoice || voiceStore.load().speakAllReplies)) {
                speak(reply, continueListening = fromVoice, forceListen = forceCallListen)
            }
        }
    }

    /**
     * Кнопка микрофона: во время озвучки останавливает речь; во время прослушивания просит закончить
     * и выдать услышанное; иначе начинает слушать. Распознанная фраза уходит в чат один раз.
     */
    fun toggleVoice() {
        if (speakJob?.isActive == true) {
            stopSpeaking()
            return
        }
        if (voiceJob?.isActive == true) {
            stt.stop()
            return
        }
        startListening()
    }

    private fun handleCallConfirmation(text: String) {
        val target = pendingCall ?: return
        when (PhoneCommandParser.parseCallConfirmation(text)) {
            PhoneCommandParser.CallConfirmation.YES -> {
                if (ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                    pendingCall = null
                    phone.callNow(target)
                } else {
                    _ui.update { it.copy(callPermissionRequested = true) }
                }
            }
            PhoneCommandParser.CallConfirmation.NO -> {
                pendingCall = null
                speak("Хорошо, вызов отменён.", continueListening = false)
            }
            PhoneCommandParser.CallConfirmation.UNKNOWN -> {
                speak("Не расслышал. Скажи «да», чтобы позвонить, или «нет», чтобы отменить.", continueListening = false, forceListen = true)
            }
        }
    }

    fun onCallPermissionResult(granted: Boolean) {
        _ui.update { it.copy(callPermissionRequested = false) }
        val target = pendingCall ?: return
        pendingCall = null
        if (granted) phone.callNow(target) else speak("Разрешение на звонки не получено. Вызов отменён.", continueListening = false)
    }

    private fun startListening() {
        if (voiceJob?.isActive == true || _ui.value.sending) return
        _ui.update { it.copy(error = null, canRetry = false, partialText = "") }
        voiceJob = viewModelScope.launch {
            try {
                stt.listen().collect { event ->
                    when (event) {
                        SttEvent.Listening -> _ui.update { it.copy(listening = true) }
                        is SttEvent.Partial -> _ui.update { it.copy(partialText = event.text) }
                        is SttEvent.Final -> send(event.text, fromVoice = true)
                        is SttEvent.Error -> _ui.update { it.copy(error = event.message, canRetry = false) }
                    }
                }
            } finally {
                _ui.update { it.copy(listening = false, partialText = "") }
            }
        }
    }

    /** Полностью прерывает прослушивание и озвучку (например, когда приложение ушло в фон). */
    fun cancelVoice() {
        voiceJob?.cancel()
        stopSpeaking()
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
            var reply: String? = null
            try {
                reply = requestReply(id)
            } finally {
                _ui.update { it.copy(sending = false) }
            }
            if (reply != null && voiceStore.load().speakAllReplies) speak(reply, continueListening = false)
        }
    }

    /** Сохраняет ответ в историю и возвращает его текст; при ошибке показывает её и возвращает null. */
    private suspend fun requestReply(conversationId: Long): String? {
        val history = buildHistory(dao.messagesOnce(conversationId))
        return when (val result = provider.reply(history)) {
            is AiResult.Success -> {
                saveReply(conversationId, result.text)
                result.text
            }
            is AiResult.Failure -> {
                _ui.update { it.copy(error = result.message, canRetry = true) }
                null
            }
        }
    }

    private suspend fun saveReply(conversationId: Long, text: String) {
        val now = System.currentTimeMillis()
        dao.insertMessage(
            MessageEntity(conversationId = conversationId, role = ROLE_ASSISTANT, text = text, createdAt = now),
        )
        dao.touch(conversationId, now)
    }

    // ---------- Озвучка ----------

    private fun speak(text: String, continueListening: Boolean, forceListen: Boolean = false) {
        speakJob?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _ui.update { it.copy(speaking = true) }
            try {
                val settings = voiceStore.load()
                val prep = prepareTts(settings)
                if (!prep.ready) {
                    _ui.update { it.copy(error = prep.message ?: "Озвучка недоступна.", canRetry = false) }
                    _voiceUi.update { it.copy(message = prep.message ?: "Озвучка недоступна.") }
                    return@launch
                }
                if (prep.message != null) _ui.update { it.copy(error = prep.message, canRetry = false) }
                // Ссылки на источники показываем в чате, но вслух не читаем.
                val spoken = text.substringBefore(SOURCES_MARK)
                currentTtsText = spoken
                VoiceTimings.firstSoundNanos = 0L
                val timedSound = timingSoundPending
                timingSoundPending = false
                startBargeInCaptureIfReady()
                if (timedSound) watchFirstSound(System.nanoTime())
                val problem = tts.speak(spoken, settings.speed, settings.voiceId)
                if (bargeInTriggered) {
                    // TTS was stopped by VAD; let the independent capture finish ASR before cleanup.
                    bargeInJob?.join()
                    return@launch
                }
                if (problem != null) {
                    _ui.update { it.copy(error = problem, canRetry = false) }
                    _voiceUi.update { it.copy(message = problem) }
                    return@launch
                }
                if (forceListen || (continueListening && settings.keepListening)) {
                    delay(RELISTEN_DELAY_MS)
                    startListening()
                }
            } finally {
                bargeInJob?.cancel()
                bargeInJob = null
                currentTtsText = ""
                bargeInTriggered = false
                if (speakJob === coroutineContext[Job]) _ui.update { it.copy(speaking = false) }
            }
        }
        speakJob = job
        job.start()
    }

    private fun stopSpeaking() {
        soundWatchJob?.cancel()
        soundWatchJob = null
        bargeInJob?.cancel()
        bargeInJob = null
        bargeInTriggered = false
        currentTtsText = ""
        speakJob?.cancel()
        speakJob = null
        tts.stop()
        _ui.update { it.copy(speaking = false) }
    }

    /** Ждёт, пока Piper отдаст первый звук в динамик, и дописывает это время в строку замера. */
    private fun watchFirstSound(startNanos: Long) {
        soundWatchJob?.cancel()
        soundWatchJob = viewModelScope.launch {
            val deadline = System.nanoTime() + SOUND_WATCH_TIMEOUT_NANOS
            while (isActive && VoiceTimings.firstSoundNanos == 0L && System.nanoTime() < deadline) {
                delay(20)
            }
            val firstSound = VoiceTimings.firstSoundNanos
            if (firstSound != 0L) {
                timingSoundMs = (firstSound - startNanos) / 1_000_000
                publishTiming()
            }
        }
    }

    /** Текст замера: срабатывание, потом этапы задержки ответа. null, если замеров ещё не было. */
    private fun timingText(): String? {
        val lines = mutableListOf<String>()
        timingDetect?.let { lines += it }
        val stages = mutableListOf<String>()
        if (timingFinishMs >= 0) stages += "распознавание после конца фразы $timingFinishMs мс"
        if (timingReplyMs >= 0) stages += "ответ целиком $timingReplyMs мс"
        if (timingSoundMs >= 0) stages += "до первого звука озвучки $timingSoundMs мс"
        if (stages.isNotEmpty()) {
            lines += stages.joinToString("; ") + ". Плюс пауза конца фразы ${BargeInController.END_SILENCE_MS} мс."
        }
        timingAi?.let { lines += it }
        return if (lines.isEmpty()) null else lines.joinToString("\n")
    }

    private fun publishTiming() {
        val text = timingText() ?: return
        _voiceUi.update { it.copy(bargeInStatus = text) }
    }

    /**
     * Opens the live microphone only while TTS is playing and only when the user has
     * explicitly installed both offline models and granted microphone permission.
     * Failure is fail-closed: TTS continues normally, without pretending barge-in is active.
     */
    private fun startBargeInCaptureIfReady() {
        bargeInJob?.cancel()
        bargeInJob = null
        bargeInTriggered = false
        if (bargeInModelStorage.installed() == null) {
            _voiceUi.update { it.copy(bargeInStatus = "Автоперебивание выключено: сначала загрузите офлайн-модели в настройках.") }
            return
        }
        if (ContextCompat.checkSelfPermission(getApplication(), android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _voiceUi.update { it.copy(bargeInStatus = "Автоперебивание выключено: нет разрешения на микрофон.") }
            return
        }
        _voiceUi.update { it.copy(bargeInStatus = "Запускаю микрофон и проверяю AEC на рабочей аудиосессии…") }
        bargeInJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                bargeInController.listen(
                    ttsText = currentTtsText,
                    onSpeechDetected = {
                        withContext(Dispatchers.Main.immediate) {
                            // Stop playback immediately, then keep the mic open briefly to finish ASR.
                            bargeInTriggered = true
                            tts.stop()
                        }
                    },
                    onInterruption = { phrase ->
                        withContext(Dispatchers.Main.immediate) {
                            send(phrase, fromVoice = true)
                        }
                    },
                    onTiming = { line ->
                        withContext(Dispatchers.Main.immediate) {
                            timingDetect = line
                            timingFinishMs = -1
                            timingReplyMs = -1
                            timingSoundMs = -1
                            publishTiming()
                        }
                    },
                    onFinish = { ms ->
                        withContext(Dispatchers.Main.immediate) {
                            timingFinishMs = ms
                            timingPending = true
                            publishTiming()
                        }
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    _voiceUi.update {
                        it.copy(bargeInStatus = "Автоперебивание выключено: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    /** Готовит выбранный движок; если он не запустился, пробует системный по умолчанию. */
    private suspend fun prepareTts(settings: VoiceSettings): TtsPrep {
        val problem = tts.prepare(settings.enginePackage) ?: return TtsPrep(true, null)
        if (settings.enginePackage == null) return TtsPrep(false, problem)
        return if (tts.prepare(null) == null) {
            TtsPrep(true, "Выбранный голосовой движок не запустился, отвечаю системным голосом.")
        } else {
            TtsPrep(false, problem)
        }
    }

    // ---------- Настройки голоса ----------

    fun loadVoiceOptions() {
        checkBargeInAudio()
        _voiceUi.update {
            it.copy(
                bargeInModelsStatus = if (bargeInModelStorage.installed() != null) {
                    "Офлайн-модели T-one и Silero установлены."
                } else {
                    "Офлайн-модели перебивания ещё не загружены."
                },
            )
        }
        optionsJob?.cancel()
        _voiceUi.update { it.copy(loading = true, message = null, engines = tts.installedEngines()) }
        optionsJob = viewModelScope.launch {
            val prep = prepareTts(_voiceUi.value.settings)
            _voiceUi.update {
                it.copy(
                    loading = false,
                    voices = if (prep.ready) tts.availableVoices() else emptyList(),
                    message = prep.message ?: tts.crashReport(),
                )
            }
        }
    }

    /**
     * Проверяет доступность AEC/NS на отдельной AudioRecord-сессии.
     * Результат проверки идёт первой строкой, последний замер перебивания (если был) остаётся под ним.
     */
    private fun checkBargeInAudio() {
        audioProbeJob?.cancel()
        if (!_ui.value.speaking) {
            _voiceUi.update { it.copy(bargeInStatus = "Проверяю поддержку эхоподавления телефоном…") }
        }
        audioProbeJob = viewModelScope.launch {
            val result = BargeInAudioProbe.inspect()
            val timing = timingText()
            // The probe uses a separate VOICE_RECOGNITION session. Its result must never
            // overwrite the live VOICE_COMMUNICATION capture status while TTS is speaking.
            if (!_ui.value.speaking && bargeInJob?.isActive != true) {
                _voiceUi.update {
                    it.copy(bargeInStatus = if (timing == null) result.message else result.message + "\n\n" + timing)
                }
            }
        }
    }

    /** Загружает офлайн-модели только по явному нажатию в настройках. */
    fun downloadBargeInModels() {
        if (bargeInModelsJob?.isActive == true) return
        if (bargeInModelStorage.installed() != null) {
            _voiceUi.update { it.copy(bargeInModelsStatus = "Офлайн-модели T-one и Silero уже установлены. Запуск перебивания выполняется автоматически во время озвучки.") }
            return
        }
        bargeInModelsJob = viewModelScope.launch {
            _voiceUi.update { it.copy(bargeInModelsLoading = true, bargeInModelsStatus = "Готовлю загрузку T-one и Silero. Нужно около 150 МБ и стабильный интернет.") }
            val result = withContext(Dispatchers.IO) {
                val ownerJob = coroutineContext[Job]
                bargeInModelStorage.ensureInstalled(
                    isActive = { ownerJob?.isActive == true },
                    onProgress = { progress ->
                        val doneMb = progress.downloadedBytes / 1_000_000
                        val totalMb = if (progress.totalBytes > 0) " из " + (progress.totalBytes / 1_000_000) + " МБ" else " МБ"
                        _voiceUi.update { it.copy(bargeInModelsStatus = "Скачиваю " + progress.fileName + ": " + doneMb + totalMb + "…") }
                    },
                )
            }
            val message = when (result) {
                is BargeInModelStorage.Result.Success -> "Модели T-one и Silero установлены и проверены. Перебивание запускается автоматически во время озвучки, если разрешён доступ к микрофону."
                is BargeInModelStorage.Result.Failure -> result.message
            }
            _voiceUi.update { it.copy(bargeInModelsLoading = false, bargeInModelsStatus = message) }
        }
    }

    fun setEngine(pkg: String?) {
        stopSpeaking()
        downloadJob?.cancel()
        updateSettings { it.copy(enginePackage = pkg, voiceId = null) }
        _voiceUi.update { it.copy(voices = emptyList()) }
        loadVoiceOptions()
        if (pkg == RoutingTtsEngine.PIPER_PACKAGE) downloadVoice(null)
    }

    fun setVoice(id: String?) {
        updateSettings { it.copy(voiceId = id) }
        if (_voiceUi.value.settings.enginePackage == RoutingTtsEngine.PIPER_PACKAGE) downloadVoice(id)
    }

    /** Скачивает выбранный голос Piper (если его ещё нет), показывая прогресс и ошибки в настройках. */
    private fun downloadVoice(voiceId: String?) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _voiceUi.update { it.copy(message = "Проверяю голос… Если его нет на телефоне, начнётся загрузка (порядка 60–100 МБ, нужен интернет).") }
            val problem = tts.downloadVoice(voiceId) { done, total ->
                val mb = done / 1_000_000
                val text = if (total > 0) "Скачиваю голос: $mb из ${total / 1_000_000} МБ…" else "Скачиваю голос: $mb МБ…"
                _voiceUi.update { it.copy(message = text) }
            }
            _voiceUi.update {
                it.copy(
                    voices = if (it.settings.enginePackage == RoutingTtsEngine.PIPER_PACKAGE) tts.availableVoices() else it.voices,
                    message = problem ?: "Голос готов, можно слушать образец.",
                )
            }
        }
    }

    fun setSpeed(speed: Float) = updateSettings { it.copy(speed = speed.coerceIn(0.5f, 2.0f)) }

    fun setSpeakAll(on: Boolean) = updateSettings { it.copy(speakAllReplies = on) }

    fun setKeepListening(on: Boolean) = updateSettings { it.copy(keepListening = on) }

    /** Образец голоса: повторное нажатие во время речи останавливает её. */
    fun testVoice() {
        if (speakJob?.isActive == true) {
            stopSpeaking()
            return
        }
        speak("Привет! Я Жорик. Вот так я буду с тобой разговаривать.", continueListening = false)
    }

    private fun updateSettings(change: (VoiceSettings) -> VoiceSettings) {
        val next = change(_voiceUi.value.settings)
        voiceStore.save(next)
        _voiceUi.update { it.copy(settings = next) }
    }

    // ---------- Остальное ----------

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
        stopSpeaking()
        _conversationId.value = null
        _ui.update { it.copy(error = null, canRetry = false) }
    }

    fun openConversation(id: Long) {
        stopSpeaking()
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

    override fun onCleared() {
        tts.shutdown()
    }

    private companion object {
        const val KEY_NAME = "gigachat_auth_key"
        const val SOURCES_MARK = "\n\nИсточники:"
        const val MAX_HISTORY_CHARS = 24_000
        const val RELISTEN_DELAY_MS = 400L
        const val SOUND_WATCH_TIMEOUT_NANOS = 20_000_000_000L
        const val SYSTEM_PROMPT = "Ты — Жорик, личный голосовой помощник. Отвечай по-русски, по делу и без лишней воды. Если не знаешь ответа, честно скажи об этом."
    }
}
