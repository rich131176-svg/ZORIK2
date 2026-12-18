package ru.zhorik.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.zhorik.app.memory.MessageEntity
import ru.zhorik.app.memory.ROLE_USER

@Composable
fun ChatScreen(
    messages: List<MessageEntity>,
    sending: Boolean,
    listening: Boolean,
    speaking: Boolean,
    partialText: String,
    error: String?,
    canRetry: Boolean,
    hasKey: Boolean,
    onSend: (String) -> Unit,
    onMicClick: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onNewChat: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, sending) {
        val count = messages.size + if (sending) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    Column(modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Жорик", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onNewChat) { Text("Новый") }
            TextButton(onClick = onOpenHistory) { Text("История") }
            TextButton(onClick = onOpenSettings) { Text("Настройки") }
        }

        if (messages.isEmpty() && !sending) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (hasKey) {
                        "Напишите сообщение Жорику или нажмите на микрофон"
                    } else {
                        "Чтобы начать, откройте «Настройки» и вставьте ключ GigaChat"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { message -> Bubble(message) }
                if (sending) {
                    item { Text("Жорик думает…", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }

        if (error != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                    Row {
                        if (canRetry) TextButton(onClick = onRetry, enabled = !sending) { Text("Повторить") }
                        TextButton(onClick = onDismissError) { Text("Закрыть") }
                    }
                }
            }
        }

        if (listening) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    if (partialText.isBlank()) "Слушаю…" else "Слушаю: $partialText",
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (speaking) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    "Жорик говорит… Нажмите «Стоп», чтобы остановить.",
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Сообщение") },
                maxLines = 5,
            )
            Button(
                onClick = onMicClick,
                enabled = listening || speaking || !sending,
            ) { Text(if (listening || speaking) "Стоп" else "Голос") }
            Button(
                onClick = {
                    onSend(input)
                    input = ""
                },
                enabled = !sending && input.isNotBlank(),
            ) { Text("Отправить") }
        }
    }
}

@Composable
private fun Bubble(message: MessageEntity) {
    val isUser = message.role == ROLE_USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            SelectionContainer {
                Text(
                    text = remember(message.text) { message.text.toClickableLinks() },
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}


private fun String.toClickableLinks() = buildAnnotatedString {
    val markdownLink = Regex("""\[([^\]]+)]\((https?://[^)\s]+)\)""")
    var cursor = 0
    markdownLink.findAll(this@toClickableLinks).forEach { match ->
        append(this@toClickableLinks.substring(cursor, match.range.first))
        val label = match.groupValues[1]
        val rawUrl = match.groupValues[2].trimEnd('.', ',', ';', ')', ']')
        val start = length
        append(label)
        if (rawUrl.startsWith("https://", ignoreCase = true) || rawUrl.startsWith("http://", ignoreCase = true)) {
            addLink(LinkAnnotation.Url(rawUrl), start, length)
        }
        cursor = match.range.last + 1
    }
    append(this@toClickableLinks.substring(cursor))
}
