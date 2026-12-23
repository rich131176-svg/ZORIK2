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
const val TAVILY_PROXY_URL_NAME = "tavily_proxy_url"
const val TAVILY_PROXY_TOKEN_NAME = "tavily_proxy_token"

/** Ключ интернет-поиска: хранится в том же защищённом хранилище, что и ключ GigaChat. */
@Composable
fun SearchSettingsSection() {
    val context = LocalContext.current
    val secrets = remember { SecretStore(context.applicationContext) }
    var savedKey by remember { mutableStateOf(secrets.load(TAVILY_KEY_NAME)) }
    var savedProxyUrl by remember { mutableStateOf(secrets.load(TAVILY_PROXY_URL_NAME)) }
    var hasProxyToken by remember { mutableStateOf(!secrets.load(TAVILY_PROXY_TOKEN_NAME).isNullOrBlank()) }
    var proxyUrlInput by remember { mutableStateOf(savedProxyUrl.orEmpty()) }
    var proxyTokenInput by remember { mutableStateOf("") }
    val hasKey = !savedKey.isNullOrBlank()
    var input by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Поиск в интернете (Tavily)", style = MaterialTheme.typography.titleMedium)
        Text(
            "Бесплатно 1000 кредитов в месяц, обычный поиск стоит один кредит. Запросы поиска уходят в Tavily.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(if (hasKey) "Ключ Tavily: сохранён" else "Ключ Tavily: не задан", style = MaterialTheme.typography.bodyLarge)
        Text(if (!savedProxyUrl.isNullOrBlank() && hasProxyToken) "Прокси: настроен" else "Прокси: не настроен", style = MaterialTheme.typography.bodyLarge)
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
        Text("Серверный прокси (рекомендуется при сетевых блокировках)", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = proxyUrlInput,
            onValueChange = { proxyUrlInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("HTTPS URL Worker, заканчивается на /search") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = proxyTokenInput,
            onValueChange = { proxyTokenInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (hasProxyToken) "Новый токен прокси (пусто = оставить текущий)" else "Токен прокси") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(
            onClick = {
                val endpoint = proxyUrlInput.trim()
                message = if (!endpoint.startsWith("https://") || !endpoint.endsWith("/search")) {
                    "Нужен HTTPS URL Worker с путём /search."
                } else if (!hasProxyToken && proxyTokenInput.isBlank()) {
                    "Введите токен прокси."
                } else try {
                    secrets.save(TAVILY_PROXY_URL_NAME, endpoint)
                    if (proxyTokenInput.isNotBlank()) {
                        secrets.save(TAVILY_PROXY_TOKEN_NAME, proxyTokenInput.trim())
                        proxyTokenInput = ""
                    }
                    savedProxyUrl = endpoint
                    hasProxyToken = !secrets.load(TAVILY_PROXY_TOKEN_NAME).isNullOrBlank()
                    "Настройки прокси сохранены в защищённом хранилище."
                } catch (_: Exception) {
                    "Не удалось сохранить настройки прокси."
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Сохранить настройки прокси") }
        OutlinedButton(
            onClick = {
                secrets.delete(TAVILY_PROXY_URL_NAME)
                secrets.delete(TAVILY_PROXY_TOKEN_NAME)
                savedProxyUrl = null
                proxyUrlInput = ""
                proxyTokenInput = ""
                hasProxyToken = false
                message = "Настройки прокси удалены. Поиск вернётся к прямому подключению."
            },
            enabled = !savedProxyUrl.isNullOrBlank() || hasProxyToken,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Отключить прокси") }
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
    }
}
