package ru.zhorik.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ru.zhorik.app.security.SecretStore

const val TAVILY_KEY_NAME = "tavily_api_key"

/** Ключ интернет-поиска: хранится в том же защищённом хранилище, что и ключ GigaChat. */
@Composable
fun SearchSettingsSection() {
    val context = LocalContext.current
    val secrets = remember { SecretStore(context.applicationContext) }
    var savedKey by remember { mutableStateOf(secrets.load(TAVILY_KEY_NAME)) }
    val hasKey = !savedKey.isNullOrBlank()
    var input by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Поиск в интернете (Tavily)", style = MaterialTheme.typography.titleMedium)
        Text(
            "Бесплатно 1000 кредитов в месяц, обычный поиск стоит один кредит. Запросы поиска уходят в Tavily.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(if (hasKey) "Ключ: сохранён" else "Ключ: не задан", style = MaterialTheme.typography.bodyLarge)
        savedKey?.let { key -> Text("Длина: ${key.length} символов · окончание: …${key.takeLast(4)}", style = MaterialTheme.typography.bodyMedium) }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Ключ Tavily") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(
            onClick = {
                message = try {
                    secrets.save(TAVILY_KEY_NAME, input.filterNot { it.isWhitespace() })
                    savedKey = secrets.load(TAVILY_KEY_NAME)
                    input = ""
                    "Ключ поиска сохранён."
                } catch (e: Exception) {
                    "Не удалось сохранить ключ."
                }
            },
            enabled = input.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Сохранить ключ поиска") }
        OutlinedButton(
            onClick = {
                secrets.delete(TAVILY_KEY_NAME)
                savedKey = null
                message = "Ключ поиска удалён."
            },
            enabled = hasKey,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Удалить ключ поиска") }
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
    }
}
