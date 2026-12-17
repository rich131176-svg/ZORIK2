package ru.zhorik.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.zhorik.app.ui.chat.ChatScreen
import ru.zhorik.app.ui.chat.ChatViewModel
import ru.zhorik.app.ui.history.HistoryScreen
import ru.zhorik.app.ui.settings.SettingsScreen
import ru.zhorik.app.ui.settings.VoiceActions
import ru.zhorik.app.ui.theme.ZhorikTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ZhorikTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val vm: ChatViewModel = viewModel()
                    val ui by vm.ui.collectAsStateWithLifecycle()
                    val voiceUi by vm.voiceUi.collectAsStateWithLifecycle()
                    val messages by vm.messages.collectAsStateWithLifecycle()
                    val conversations by vm.conversations.collectAsStateWithLifecycle()
                    var screen by rememberSaveable { mutableStateOf("chat") }

                    BackHandler(enabled = screen != "chat") { screen = "chat" }

                    // При входе в настройки подгружаем список голосовых движков и голосов.
                    LaunchedEffect(screen) {
                        if (screen == "settings") vm.loadVoiceOptions()
                    }

                    // Когда приложение уходит с экрана, прослушивание и озвучка прерываются:
                    // Android всё равно не даёт обычному приложению слушать микрофон в фоне.
                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_STOP) vm.cancelVoice()
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }

                    val callPermission = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission(),
                    ) { granted ->
                        vm.onCallPermissionResult(granted)
                    }

                    LaunchedEffect(ui.callPermissionRequested) {
                        if (ui.callPermissionRequested) callPermission.launch(Manifest.permission.CALL_PHONE)
                    }

                    val micPermission = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission(),
                    ) { granted ->
                        if (granted) {
                            vm.toggleVoice()
                        } else {
                            val permanent = !ActivityCompat.shouldShowRequestPermissionRationale(
                                this@MainActivity,
                                Manifest.permission.RECORD_AUDIO,
                            )
                            vm.reportMicDenied(permanent)
                        }
                    }

                    when (screen) {
                        "settings" -> SettingsScreen(
                            hasKey = ui.hasKey,
                            certCount = ui.certCount,
                            checking = ui.checking,
                            message = ui.settingsMessage,
                            speaking = ui.speaking,
                            voice = voiceUi,
                            voiceActions = VoiceActions(
                                onEngine = vm::setEngine,
                                onVoice = vm::setVoice,
                                onSpeed = vm::setSpeed,
                                onSpeakAll = vm::setSpeakAll,
                                onKeepListening = vm::setKeepListening,
                                onTest = vm::testVoice,
                                onDownloadBargeInModels = vm::downloadBargeInModels,
                            ),
                            onSaveKey = vm::saveKey,
                            onDeleteKey = vm::deleteKey,
                            onCheck = vm::checkConnection,
                            onBack = { screen = "chat" },
                        )
                        "history" -> HistoryScreen(
                            conversations = conversations,
                            onOpen = {
                                vm.openConversation(it)
                                screen = "chat"
                            },
                            onDelete = vm::deleteConversation,
                            onClearAll = vm::clearAllHistory,
                            onBack = { screen = "chat" },
                        )
                        else -> ChatScreen(
                            messages = messages,
                            sending = ui.sending,
                            listening = ui.listening,
                            speaking = ui.speaking,
                            partialText = ui.partialText,
                            error = ui.error,
                            canRetry = ui.canRetry,
                            hasKey = ui.hasKey,
                            onSend = { vm.send(it) },
                            onMicClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) vm.toggleVoice() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onRetry = vm::retry,
                            onDismissError = vm::dismissError,
                            onNewChat = vm::newChat,
                            onOpenHistory = { screen = "history" },
                            onOpenSettings = { screen = "settings" },
                        )
                    }
                }
            }
        }
    }
}
