package ru.zhorik.app.search

/**
 * Решает, можно ли вообще предложить модели поиск в интернете. Для болтовни, шуток и счёта
 * поиск не предлагается, чтобы не тратить время и кредиты. Проверка нарочно щедрая: лучше иногда
 * предложить поиск лишний раз, чем ответить на вопрос о текущих событиях из устаревших знаний.
 */
object SearchGate {

    private val markers = listOf(
        "погод", "прогноз", "температур", "дожд",
        "новост", "сегодня", "сейчас", "вчера", "завтра", "послезавтра",
        "на этой неделе", "в этом году", "в этом месяце", "2025", "2026", "2027",
        "последн", "свеж", "актуальн", "текущ",
        "курс", "котировк", "акции", "биткоин", "биткойн", "нефт", "бензин",
        "цена", "цены", "стоимост", "сколько стоит", "отзыв", "обзор",
        "кто сейчас", "президент", "премьер", "чемпион", "кто выиграл", "кто победил",
        "результат матч", "счет матч", "выйдет", "вышел", "вышла", "вышло", "релиз",
        "расписан", "пробки", "афиш", "режим работы", "до скольки", "работает ли", "открыт ли",
        "в интернете", "в сети", "найди", "поищи", "загугли", "гугли", "гугл", "яндекс",
    )

    private val followUpStarts = listOf("а ", "и ", "ну ", "тогда ")

    private fun normalize(text: String): String =
        text.lowercase().replace('ё', 'е').trim().trimStart { !it.isLetterOrDigit() }

    fun needsFreshInfo(text: String): Boolean {
        val s = normalize(text)
        return markers.any { it in s }
    }

    /**
     * Короткое уточнение после ответа с поиском («а в Казани?»): в нём нет ключевых слов,
     * но ищется то же самое. Любой новый вопрос без «а», «и», «ну» в начале уточнением не считается.
     */
    private fun isFollowUp(text: String): Boolean {
        val s = normalize(text)
        val words = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.size <= 6 && followUpStarts.any { s.startsWith(it) }
    }

    fun allowSearch(question: String, previousAnswerHadSources: Boolean): Boolean =
        needsFreshInfo(question) || (previousAnswerHadSources && isFollowUp(question))
}
