package ru.zhorik.app.search

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class SearchHit(val title: String, val url: String, val published: String, val text: String)

sealed interface SearchResult {
    data class Success(val hits: List<SearchHit>) : SearchResult
    data class Failure(val message: String) : SearchResult
}

interface WebSearch {
    /** Блокирующий запрос: вызывать только вне главного потока. */
    fun search(query: String): SearchResult
}

/**
 * Tavily Search. Обычный (basic) поиск стоит один кредит. Ключ нигде не логируется.
 */
class TavilySearch(private val keyProvider: () -> String?) : WebSearch {

    override fun search(query: String): SearchResult {
        val key = keyProvider()?.trim().orEmpty()
        if (key.isEmpty()) return SearchResult.Failure("ключ поиска Tavily не задан")
        return try {
            request(key, query)
        } catch (e: IOException) {
            SearchResult.Failure("нет связи с сервисом поиска")
        } catch (e: JSONException) {
            SearchResult.Failure("сервис поиска прислал непонятный ответ")
        }
    }

    private fun request(key: String, query: String): SearchResult {
        val body = JSONObject()
            .put("query", query)
            .put("search_depth", "basic")
            .put("max_results", MAX_RESULTS)
            .put("include_raw_content", "text")
            .put("include_published_date", true)
            .toString()
        val connection = URL(URL_SEARCH).openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) return SearchResult.Failure(errorText(code, readErrorBody(connection), key))
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val results = JSONObject(text).getJSONArray("results")
            val hits = (0 until results.length()).map { index ->
                val item = results.getJSONObject(index)
                val page = item.stringOrEmpty("raw_content").ifBlank { item.stringOrEmpty("content") }
                SearchHit(
                    title = item.stringOrEmpty("title"),
                    url = item.getString("url"),
                    published = item.stringOrEmpty("published_date"),
                    text = page.take(MAX_PAGE_CHARS),
                )
            }
            return if (hits.isEmpty()) SearchResult.Failure("поиск ничего не нашёл") else SearchResult.Success(hits)
        } finally {
            connection.disconnect()
        }
    }

    private fun readErrorBody(connection: HttpsURLConnection): String = try {
        connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }?.take(MAX_ERROR_CHARS).orEmpty()
    } catch (_: Exception) {
        ""
    }

    private fun JSONObject.stringOrEmpty(name: String) = if (isNull(name)) "" else optString(name)

    private fun errorText(code: Int, rawBody: String, key: String): String {
        val reason = try {
            val json = JSONObject(rawBody)
            sequenceOf("detail", "message", "error", "description")
                .mapNotNull { name ->
                    when (val value = json.opt(name)) {
                        is String -> value
                        is JSONObject -> value.optString("message").ifBlank { value.optString("detail") }
                        else -> null
                    }
                }
                .firstOrNull { it.isNotBlank() }.orEmpty()
        } catch (_: JSONException) {
            rawBody
        }
        val safeReason = reason
            .replace(key, "[секрет скрыт]")
            .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [секрет скрыт]")
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .trim()
            .take(MAX_ERROR_CHARS)
        val label = when (code) {
            401 -> "ключ Tavily не принят"
            403 -> "Tavily запретил доступ"
            429 -> "слишком много запросов к поиску"
            432, 433 -> "закончился лимит Tavily"
            else -> "ошибка сервиса поиска"
        }
        return "$label (HTTP $code)" + if (safeReason.isBlank()) "" else ": $safeReason"
    }

    private companion object {
        const val URL_SEARCH = "https://api.tavily.com/search"
        const val MAX_RESULTS = 4
        const val MAX_PAGE_CHARS = 2_500
        const val MAX_ERROR_CHARS = 300
    }
}
