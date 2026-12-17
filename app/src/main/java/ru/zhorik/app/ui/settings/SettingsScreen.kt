package ru.zhorik.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ru.zhorik.app.BuildConfig

@Composable
fun SettingsScreen(
    hasKey: Boolean,
    certCount: Int,
    checking: Boolean,
    message: String?,
    speaking: Boolean,
    voice: VoiceUiState,
    voiceActions: VoiceActions,
    onSaveKey: (String) -> Unit,
    onDeleteKey: () -> Unit,
    onCheck: () -> Unit,
    onBack: () -> Unit,
) {
    var keyInput by rememberSaveable { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Назад") }
            Text("Настройки", style = MaterialTheme.typography.titleLarge)
        }

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("GigaChat", style = MaterialTheme.typography.titleMedium)
            Text(
                "Тариф для физлиц (GIGACHAT_API_PERS). Приложение ничего не покупает: когда токены кончатся, увидите ошибку.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                if (hasKey) "Ключ: сохранён" else "Ключ: не задан",
                style = MaterialTheme.typography.bodyLarge,
            )
            OutlinedTextField(
                value = keyInput,
                onValueChange = { keyInput = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ключ авторизации") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            Button(
                onClick = {
                    onSaveKey(keyInput)
                    keyInput = ""
                },
                enabled = keyInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Сохранить ключ") }
            OutlinedButton(
                onClick = onCheck,
                enabled = hasKey && !checking,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (checking) "Проверяю…" else "Проверить подключение") }
            OutlinedButton(
                onClick = onDeleteKey,
                enabled = hasKey,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Удалить ключ") }

            if (message != null) {
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }

            SearchSettingsSection()

            VoiceSettingsSection(state = voice, speaking = speaking, actions = voiceActions)

            Text("Диагностика", style = MaterialTheme.typography.titleMedium)
            Text(
                if (certCount > 0) {
                    "Сертификатов Минцифры в приложении: $certCount"
                } else {
                    "Сертификат Минцифры не найден в приложении. Без него GigaChat, скорее всего, не подключится."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("Версия приложения: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
