package ru.zhorik.app.search

import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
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
 * Извлекает человекочитаемую причину из форматов ошибок Tavily.
 * Например: {"detail":{"error":"Invalid API key"}}.
 */
internal fun isCloudFrontErrorPage(rawBody: String): Boolean =
    rawBody.contains("The request could not be satisfied", ignoreCase = true) &&
        (rawBody.contains("cloudfront", ignoreCase = true) ||
            rawBody.contains("403 ERROR", ignoreCase = true))

internal fun extractCloudFrontRequestId(rawBody: String): String? =
    Regex("""(?i)Request ID:\\s*([A-Za-z0-9_+/=-]+)""")
        .find(rawBody)?.groupValues?.getOrNull(1)

internal fun extractTavilyErrorReason(rawBody: String): String {
    if (rawBody.isBlank()) return ""
    return try {
        val root = JSONObject(rawBody)
        val detail = root.opt("detail")
        val nestedDetail = detail as? JSONObject
        val error = root.opt("error")
        val nestedError = error as? JSONObject

        sequenceOf(
            (detail as? String),
            nestedDetail?.optString("error"),
            nestedDetail?.optString("message"),
            nestedDetail?.optString("detail"),
            (error as? String),
            nestedError?.optString("message"),
            nestedError?.optString("detail"),
            nestedError?.optString("code"),
            root.optString("message"),
            root.optString("description"),
        ).firstOrNull { !it.isNullOrBlank() }.orEmpty()
    } catch (_: JSONException) {
        rawBody
    }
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
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "Zhorik-Android/0.5")
            // Tavily SDKs identify their client with this header; send a stable app identifier.
            connection.setRequestProperty("X-Client-Source", "zhorik-android")
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = readErrorBody(connection)
                return SearchResult.Failure(
                    errorText(
                        code = code,
                        rawBody = errorBody,
                        key = key,
                        cloudFrontRequestId = connection.getHeaderField("x-amz-cf-id")
                            ?: extractCloudFrontRequestId(errorBody),
                        xCache = connection.getHeaderField("x-cache"),
                        server = connection.getHeaderField("server"),
                    ),
                )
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

    private fun readErrorBody(connection: HttpsURLConnection): String {
        return try {
            val stream = connection.errorStream ?: return ""
            stream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(512)
                var remaining = MAX_ERROR_BODY_BYTES
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    remaining -= count
                }
                output.toString(Charsets.UTF_8.name())
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun JSONObject.stringOrEmpty(name: String) = if (isNull(name)) "" else optString(name)

    private fun errorText(
        code: Int,
        rawBody: String,
        key: String,
        cloudFrontRequestId: String?,
        xCache: String?,
        server: String?,
    ): String {
        val isCloudFront = isCloudFrontErrorPage(rawBody) ||
            xCache?.contains("cloudfront", ignoreCase = true) == true
        val safeReason = if (isCloudFront) {
            buildString {
                append("запрос заблокирован на уровне CloudFront")
                cloudFrontRequestId?.takeIf { it.isNotBlank() }?.let { append("; Request ID: ").append(it) }
                xCache?.takeIf { it.isNotBlank() }?.let { append("; X-Cache: ").append(it) }
                server?.takeIf { it.isNotBlank() }?.let { append("; Server: ").append(it) }
            }
        } else {
            extractTavilyErrorReason(rawBody)
                .replace(key, "[секрет скрыт]")
                .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [секрет скрыт]")
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .trim()
        }.take(MAX_ERROR_CHARS)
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
        const val MAX_ERROR_BODY_BYTES = 4_096
    }
}
