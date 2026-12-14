package ru.zhorik.app.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {

    @Test
    fun removesMarkdownAndLinks() {
        val out = SpeechText.clean("**Привет**! Смотри https://example.com/page и `код`.")
        assertFalse(out.contains("*"))
        assertFalse(out.contains("http"))
        assertFalse(out.contains("`"))
        assertTrue(out.contains("Привет"))
    }

    @Test
    fun codeBlockIsNotReadAloud() {
        val out = SpeechText.clean("Вот пример:\n```kotlin\nval x = 1\n```\nГотово.")
        assertFalse(out.contains("val x"))
        assertTrue(out.contains("Готово"))
    }

    @Test
    fun bulletMarkersAreDropped() {
        val out = SpeechText.clean("Список:\n- первое\n- второе")
        assertFalse(out.contains("- "))
        assertTrue(out.contains("первое"))
        assertTrue(out.contains("второе"))
    }

    @Test
    fun splitKeepsChunksShortAndLosesNothing() {
        val text = "Это довольно длинное предложение для проверки. ".repeat(60).trim()
        val chunks = SpeechText.split(text, 200)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 200 })
        assertEquals(text.replace(" ", ""), chunks.joinToString("").replace(" ", ""))
    }

    @Test
    fun veryLongSentenceIsStillSplit() {
        val text = "слово ".repeat(300).trim()
        val chunks = SpeechText.split(text, 100)
        assertTrue(chunks.all { it.length <= 100 })
        assertEquals(text.replace(" ", ""), chunks.joinToString("").replace(" ", ""))
    }

    @Test
    fun blankTextGivesNoChunks() {
        assertTrue(SpeechText.split("   ").isEmpty())
    }
}
