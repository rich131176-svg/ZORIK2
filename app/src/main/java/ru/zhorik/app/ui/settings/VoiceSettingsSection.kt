package ru.zhorik.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun VoiceSettingsSection(state: VoiceUiState, speaking: Boolean, actions: VoiceActions) {
    val s = state.settings
    var speedLocal by remember(s.speed) { mutableStateOf(s.speed) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Голос Жорика", style = MaterialTheme.typography.titleMedium)
        Text(
            "Озвучка идёт через голосовые движки, установленные на телефоне. Это бесплатно, " +
                "платных сервисов в приложении нет. Другой движок можно поставить как обычное приложение, " +
                "он появится в списке ниже.",
            style = MaterialTheme.typography.bodyMedium,
        )

        Text("Перебивание речи", style = MaterialTheme.typography.titleSmall)
        Text(state.bargeInStatus, style = MaterialTheme.typography.bodyMedium)
        Text(
            "Когда Жорик говорит, приложение может слушать микрофон и останавливать озвучку по вашей фразе. " +
                "Для этого нужны офлайн-модели примерно на 150 МБ и разрешение на микрофон. " +
                "Модели загружаются только после нажатия кнопки ниже.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = actions.onDownloadBargeInModels,
            enabled = !state.bargeInModelsLoading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (state.bargeInModelsLoading) "Загружаю модели…" else "Загрузить модели перебивания")
        }
        Text(state.bargeInModelsStatus, style = MaterialTheme.typography.bodySmall)

        Text("Движок", style = MaterialTheme.typography.titleSmall)
        ChoiceRow("Системный по умолчанию", s.enginePackage == null) { actions.onEngine(null) }
        state.engines.forEach { e ->
            ChoiceRow(e.label, s.enginePackage == e.packageName) { actions.onEngine(e.packageName) }
        }

        Text("Голос", style = MaterialTheme.typography.titleSmall)
        when {
            state.loading -> Text("Загружаю список голосов…", style = MaterialTheme.typography.bodyMedium)
            state.voices.isEmpty() -> Text(
                "Русские голоса не найдены. Если ниже есть сообщение, там причина.",
                style = MaterialTheme.typography.bodyMedium,
            )
            else -> {
                ChoiceRow("Выбрать автоматически", s.voiceId == null) { actions.onVoice(null) }
                state.voices.forEach { v ->
                    val label = v.name + if (v.needsInternet) " · нужен интернет" else " · без интернета"
                    ChoiceRow(label, s.voiceId == v.id) { actions.onVoice(v.id) }
                }
            }
        }
        Text(
            "Android не сообщает, мужской голос или женский. Выберите на слух кнопкой ниже.",
            style = MaterialTheme.typography.bodySmall,
        )

        Text("Скорость речи: ${"%.1f".format(speedLocal)}×", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = speedLocal,
            onValueChange = { speedLocal = it },
            onValueChangeFinished = { actions.onSpeed(speedLocal) },
            valueRange = 0.5f..2.0f,
            steps = 14,
        )

        SwitchRow("Озвучивать все ответы, не только на голосовые вопросы", s.speakAllReplies, actions.onSpeakAll)
        SwitchRow("Слушать снова после ответа на голосовой вопрос", s.keepListening, actions.onKeepListening)

        OutlinedButton(
            onClick = actions.onTest,
            enabled = !state.loading,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (speaking) "Стоп" else "Прослушать образец") }

        if (state.message != null) {
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
