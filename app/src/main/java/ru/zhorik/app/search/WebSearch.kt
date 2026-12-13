package ru.zhorik.app.search

/** Интернет-поиск через официальный поисковый API (выбор сервиса и цены на этапе 5). */
interface WebSearch {
    suspend fun search(query: String): List<SearchSource>
}

data class SearchSource(val title: String, val url: String, val publishedAt: String?, val content: String)
