package ru.zhorik.app.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchGateTest {

    @Test
    fun freshQuestionsAllowSearch() {
        assertTrue(SearchGate.needsFreshInfo("Какая сейчас погода в Москве?"))
        assertTrue(SearchGate.needsFreshInfo("Новости за сегодня"))
        assertTrue(SearchGate.needsFreshInfo("Какой курс доллара"))
        assertTrue(SearchGate.needsFreshInfo("Найди в интернете рецепт борща"))
    }

    @Test
    fun chatterDoesNotAllowSearch() {
        assertFalse(SearchGate.needsFreshInfo("Расскажи анекдот"))
        assertFalse(SearchGate.needsFreshInfo("Сколько будет 12 на 12"))
        assertFalse(SearchGate.needsFreshInfo("Привет, как дела?"))
    }
}
