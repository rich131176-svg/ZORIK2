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
    // Tavily HTTP compatibility headers are kept aligned with the official Python SDK.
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
            .put("search_depth", "advanced")
            .put("max_results", MAX_RESULTS)
            .put("include_favicon", true)
            .put("include_usage", true)
            .toString()
        val connection = URL(URL_SEARCH).openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            // Match the successful Tavily Python SDK request headers.
            // requests.Session defaults include a requests User-Agent and Accept: */*.
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "*/*")
            connection.setRequestProperty("User-Agent", "python-requests/2.32.3")
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setRequestProperty("X-Client-Source", "tavily-python")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                // Tavily объясняет причину отказа в errorStream. Не отбрасываем её:
                // иначе пользователь видит только бесполезный номер HTTP-ошибки.
                val errorBody = connection.errorStream
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()
                return SearchResult.Failure(errorText(code, errorBody))
            }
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

    private fun JSONObject.stringOrEmpty(name: String) = if (isNull(name)) "" else optString(name)

    /** Извлекает только текстовые поля ошибки, не показывая пользователю сырой ответ сервера. */
    private fun errorText(code: Int, body: String): String {
        val detail = safeErrorDetail(body)
        return when (code) {
            400 -> withDetail("Tavily отклонил параметры запроса (400)", detail)
            401 -> withDetail("Tavily не принял API-ключ (401). Проверьте ключ в настройках поиска", detail)
            403 -> withDetail("Tavily запретил доступ (403). Возможны ограничения аккаунта или ключа", detail)
            404 -> withDetail("Адрес сервиса поиска не найден (404)", detail)
            429 -> withDetail("Слишком много запросов к Tavily (429)", detail)
            432, 433 -> withDetail("Закончился лимит Tavily", detail)
            in 500..599 -> withDetail("Сервис Tavily временно недоступен (код $code)", detail)
            else -> withDetail("Ошибка сервиса поиска, код $code", detail)
        }
    }

    private fun withDetail(summary: String, detail: String): String =
        if (detail.isBlank()) summary else "$summary: $detail"

    /**
     * Ответ может иметь вид {"detail":{"error":"..."}} или {"message":"..."}.
     * Берём только известные диагностические поля, ограничиваем длину и маскируем
     * возможные секреты. Сам запрос и заголовки авторизации сюда не передаются.
     */
    private fun safeErrorDetail(body: String): String {
        if (body.isBlank()) return ""
        val extracted = try {
            val json = JSONObject(body)
            val detail = json.opt("detail")
            when (detail) {
                is JSONObject -> listOf("error", "message", "description", "code")
                    .firstNotNullOfOrNull { key -> detail.optString(key).takeIf { it.isNotBlank() } }
                is String -> detail
                else -> listOf("error", "message", "description", "code")
                    .firstNotNullOfOrNull { key -> json.optString(key).takeIf { it.isNotBlank() } }
            }.orEmpty()
        } catch (_: JSONException) {
            // Не выводим HTML-страницы прокси/CDN и произвольный сырой ответ.
            ""
        }
        return extracted
            .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [скрыто]")
            .replace(Regex("(?i)(api[_ -]?key|token|authorization)(\\s*[:=]\\s*)[^,;\\s]+"), "$1$2[скрыто]")
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .trim()
            .take(MAX_ERROR_CHARS)
    }

    private companion object {
        const val URL_SEARCH = "https://api.tavily.com/search"
        const val MAX_RESULTS = 5
        const val MAX_PAGE_CHARS = 2_500
        const val MAX_ERROR_CHARS = 240
    }
}
