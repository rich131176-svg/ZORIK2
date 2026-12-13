package ru.zhorik.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.zhorik.app.ui.chat.ChatScreen
import ru.zhorik.app.ui.chat.ChatViewModel
import ru.zhorik.app.ui.history.HistoryScreen
import ru.zhorik.app.ui.settings.SettingsScreen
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
                    val messages by vm.messages.collectAsStateWithLifecycle()
                    val conversations by vm.conversations.collectAsStateWithLifecycle()
                    var screen by rememberSaveable { mutableStateOf("chat") }

                    BackHandler(enabled = screen != "chat") { screen = "chat" }

                    when (screen) {
                        "settings" -> SettingsScreen(
                            hasKey = ui.hasKey,
                            certCount = ui.certCount,
                            checking = ui.checking,
                            message = ui.settingsMessage,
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
                            error = ui.error,
                            canRetry = ui.canRetry,
                            hasKey = ui.hasKey,
                            onSend = vm::send,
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
