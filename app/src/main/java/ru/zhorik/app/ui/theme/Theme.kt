package ru.zhorik.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF3B5BDB),
    background = Color(0xFFFAFAFB),
    surface = Color(0xFFFAFAFB),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8DA2FB),
    background = Color(0xFF121317),
    surface = Color(0xFF121317),
)

@Composable
fun ZhorikTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
