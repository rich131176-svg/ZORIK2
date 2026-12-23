package ru.zhorik.app.search

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

data class SearchHit(val title: String, val url: String, val published: String, val text: String)

data class ProxyConfig(val endpoint: String, val token: String)

private const val MAX_PAGE_CHARS = 2_500

sealed interface SearchResult {
    data class Success(val hits: List<SearchHit>) : SearchResult
    data class Failure(val message: String) : SearchResult
}

interface WebSearch {
    /** Блокирующий запрос: вызывать только вне главного потока. */
    fun search(query: String): SearchResult
}

internal fun isCloudFrontErrorPage(rawBody: String): Boolean =
    rawBody.contains("The request could not be satisfied", ignoreCase = true) &&
        (rawBody.contains("cloudfront", ignoreCase = true) ||
            rawBody.contains("403 ERROR", ignoreCase = true))

internal fun extractCloudFrontRequestId(rawBody: String): String? =
    Regex("""(?i)Request ID:\s*([A-Za-z0-9_+/=-]+)""")
        .find(rawBody)?.groupValues?.getOrNull(1)

internal fun isHtmlErrorPage(rawBody: String, contentType: String?): Boolean {
    val type = contentType.orEmpty()
    val body = rawBody.trimStart()
    return type.contains("text/html", ignoreCase = true) ||
        body.startsWith("<!doctype html", ignoreCase = true) ||
        body.startsWith("<html", ignoreCase = true)
}

internal fun extractTavilyErrorReason(rawBody: String): String {
    if (rawBody.isBlank()) return ""
    return try {
        val root = JSONObject(rawBody)
        val detail = root.opt("detail")
        val nestedDetail = detail as? JSONObject
        val error = root.opt("error")
        val nestedError = error as? JSONObject
        sequenceOf(
            detail as? String,
            nestedDetail?.optString("error"),
            nestedDetail?.optString("message"),
            nestedDetail?.optString("detail"),
            error as? String,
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

/** Извлекает JSON-RPC ответ как из обычного JSON, так и из Streamable HTTP SSE. */
internal fun parseMcpJsonRpcResponse(rawBody: String): JSONObject? {
    val trimmed = rawBody.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("{")) {
        return try { JSONObject(trimmed) } catch (_: JSONException) { null }
    }
    val dataLines = trimmed.lineSequence()
        .filter { it.startsWith("data:") }
        .map { it.removePrefix("data:").trim() }
    return dataLines.mapNotNull { line ->
        try { JSONObject(line) } catch (_: JSONException) { null }
    }.firstOrNull { it.has("result") || it.has("error") }
}

/** Преобразует результат инструмента tavily-search в общий формат чата. */
internal fun parseMcpSearchHits(response: JSONObject): List<SearchHit> {
    val rpcResult = response.optJSONObject("result") ?: return emptyList()
    if (rpcResult.optBoolean("isError")) return emptyList()

    val structured = rpcResult.optJSONObject("structuredContent")
    val candidates = mutableListOf<JSONObject>()
    if (structured != null) {
        candidates += structured
    } else {
        val content = rpcResult.optJSONArray("content") ?: JSONArray()
        for (i in 0 until content.length()) {
            val text = content.optJSONObject(i)?.optString("text").orEmpty()
            if (text.isBlank()) continue
            try {
                candidates += JSONObject(text)
            } catch (_: JSONException) {
                // Some MCP servers wrap the JSON in a short textual preamble.
                val start = text.indexOf('{')
                val end = text.lastIndexOf('}')
                if (start >= 0 && end > start) {
                    try { candidates += JSONObject(text.substring(start, end + 1)) }
                    catch (_: JSONException) { }
                }
            }
        }
    }

    val root = candidates.firstOrNull()
    if (root == null) {
        val content = rpcResult.optJSONArray("content") ?: JSONArray()
        for (i in 0 until content.length()) {
            val text = content.optJSONObject(i)?.optString("text").orEmpty()
            if (text.isNotBlank()) return parseFormattedMcpResults(text)
        }
        return emptyList()
    }
    val results = root.optJSONArray("results") ?: return emptyList()
    return (0 until results.length()).mapNotNull { index ->
        val item = results.optJSONObject(index) ?: return@mapNotNull null
        val url = item.optString("url")
        if (url.isBlank()) return@mapNotNull null
        SearchHit(
            title = item.optString("title"),
            url = url,
            published = item.optString("published_date"),
            text = item.optString("raw_content").ifBlank { item.optString("content") }.take(MAX_PAGE_CHARS),
        )
    }
}

internal fun parseFormattedMcpResults(text: String): List<SearchHit> {
    val hits = mutableListOf<SearchHit>()
    var title = ""
    var url = ""
    val body = StringBuilder()
    fun finish() {
        if (url.isNotBlank()) hits += SearchHit(title, url, "", body.toString().trim().take(MAX_PAGE_CHARS))
        title = ""
        url = ""
        body.setLength(0)
    }
    text.lineSequence().forEach { line ->
        when {
            line.startsWith("Title: ") && url.isNotBlank() -> {
                finish()
                title = line.removePrefix("Title: ").trim()
            }
            line.startsWith("Title: ") -> title = line.removePrefix("Title: ").trim()
            line.startsWith("URL: ") -> {
                if (url.isNotBlank()) finish()
                url = line.removePrefix("URL: ").trim()
            }
            line.startsWith("Content: ") || line.startsWith("Raw Content: ") -> {
                if (body.isNotEmpty()) body.append(' ')
                body.append(line.substringAfter(": ").trim())
            }
        }
    }
    finish()
    return hits
}

internal data class TavilySearchRequestSpec(
    val authorization: String?,
    val keyless: Boolean,
    val legacyBodyAuth: Boolean,
    val body: String,
)

/** Supports current Bearer auth, legacy dev-key body auth, and official keyless mode. */
internal fun buildTavilySearchRequest(
    key: String?,
    query: String,
    legacyBodyAuth: Boolean = false,
): TavilySearchRequestSpec {
    val cleanKey = key?.trim().orEmpty()
    val useLegacyBodyAuth = cleanKey.isNotEmpty() && legacyBodyAuth
    val bodyJson = JSONObject()
        .put("query", query)
        .put("search_depth", "basic")
        .put("max_results", 4)
        .put("include_raw_content", "text")
        .put("include_published_date", true)
    if (useLegacyBodyAuth) bodyJson.put("api_key", cleanKey)
    return TavilySearchRequestSpec(
        authorization = cleanKey.takeIf { it.isNotEmpty() && !useLegacyBodyAuth }?.let { "Bearer $it" },
        keyless = cleanKey.isEmpty(),
        legacyBodyAuth = useLegacyBodyAuth,
        body = bodyJson.toString(),
    )
}

class TavilySearch(
    private val keyProvider: () -> String?,
    private val proxyConfigProvider: () -> ProxyConfig? = { null },
) : WebSearch {

    override fun search(query: String): SearchResult {
        val proxyConfig = proxyConfigProvider()
        if (proxyConfig != null) return requestProxy(query, proxyConfig)
        val key = keyProvider()?.trim().orEmpty()
        if (key.isEmpty()) return SearchResult.Failure("ключ поиска Tavily не задан")
        return try {
            val direct = request(key, query)
            if (direct is SearchResult.Failure &&
                Regex("""HTTP 403""", RegexOption.IGNORE_CASE).containsMatchIn(direct.message)
            ) {
                // Some legacy/dev Tavily keys have been reported to reject Bearer auth
                // while accepting the older api_key JSON field. Try that only after a 403.
                val legacy = try {
                    requestLegacyBodyAuth(key, query)
                } catch (e: Exception) {
                    val detail = e.message.orEmpty()
                        .replace(key, "[секрет скрыт]")
                        .replace(Regex("""[\r\n\t]+"""), " ")
                        .take(MAX_ERROR_CHARS)
                    SearchResult.Failure(detail.ifBlank { "ошибка legacy-auth запроса" })
                }
                if (legacy is SearchResult.Success) {
                    legacy
                } else {
                    // Compare /usage and try Tavily's remote MCP endpoint, then rate-limited keyless Search.
                    val usageDiagnostic = probeUsage(key)
                    val remote = try {
                        searchViaMcp(key, query)
                    } catch (e: Exception) {
                        val detail = e.message.orEmpty()
                            .replace(key, "[секрет скрыт]")
                            .replace(Regex("""(?i)tavilyApiKey=[^&\s]+"""), "tavilyApiKey=[секрет скрыт]")
                            .replace(Regex("""[\r\n\t]+"""), " ")
                            .take(MAX_ERROR_CHARS)
                        SearchResult.Failure(detail.ifBlank { "ошибка резервного MCP-маршрута" })
                    }
                    if (remote is SearchResult.Success) {
                        remote
                    } else {
                        val keyless = try {
                            requestKeyless(query)
                        } catch (e: Exception) {
                            val detail = e.message.orEmpty()
                                .replace(Regex("""[\r\n\t]+"""), " ")
                                .take(MAX_ERROR_CHARS)
                            SearchResult.Failure(detail.ifBlank { "ошибка keyless Search" })
                        }
                        if (keyless is SearchResult.Success) keyless
                        else SearchResult.Failure(
                            "REST Tavily вернул 403: ${direct.message}. " +
                                "Legacy body auth: ${(legacy as? SearchResult.Failure)?.message.orEmpty()}. " +
                                "Диагностика GET /usage: $usageDiagnostic. " +
                                "MCP: ${(remote as? SearchResult.Failure)?.message.orEmpty()}. " +
                                "Keyless Search: ${(keyless as? SearchResult.Failure)?.message.orEmpty()}"
                        )
                    }
                }
            } else {
                direct
            }
        } catch (e: IOException) {
            val detail = e.message
                ?.replace(key, "[секрет скрыт]")
                ?.replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [секрет скрыт]")
                ?.replace(Regex("[\\r\\n\\t]+"), " ")
                ?.trim()
                ?.take(MAX_ERROR_CHARS)
                .orEmpty()
            SearchResult.Failure(
                if (detail.isBlank()) "ошибка соединения с сервисом поиска"
                else "ошибка соединения с сервисом поиска: $detail"
            )
        } catch (_: JSONException) {
            SearchResult.Failure("сервис поиска прислал непонятный ответ")
        }
    }


    /** Выполняет поиск через наш Cloudflare Worker, не обращаясь к Tavily с телефона. */
    private fun requestProxy(query: String, config: ProxyConfig): SearchResult {
        val endpoint = try {
            URL(config.endpoint.trim())
        } catch (_: Exception) {
            return SearchResult.Failure("неверный адрес прокси")
        }
        val token = config.token.trim()
        if (endpoint.protocol != "https" || endpoint.host.isBlank() || token.isBlank()) {
            return SearchResult.Failure("укажите HTTPS-адрес прокси и токен в настройках поиска")
        }
        val connection = endpoint.openConnection() as? HttpsURLConnection
            ?: return SearchResult.Failure("прокси должен использовать HTTPS")
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("User-Agent", "Zhorik-Android/0.5.7")
            connection.outputStream.use {
                it.write(JSONObject().put("query", query).toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val body = readBody(connection, error = code !in 200..299)
            if (code !in 200..299) {
                val error = try { JSONObject(body).optString("error") } catch (_: Exception) { "" }
                return SearchResult.Failure(
                    when (code) {
                        401 -> "прокси отклонил токен авторизации"
                        429 -> "превышен лимит запросов прокси"
                        503 -> "прокси не настроен: проверьте секреты Cloudflare"
                        else -> "ошибка прокси HTTP $code" + if (error.isBlank()) "" else ": $error"
                    }
                )
            }
            return parseSearchResponse(body)
        } catch (e: Exception) {
            val detail = e.message.orEmpty()
                .replace(token, "[секрет скрыт]")
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .take(160)
            return SearchResult.Failure("не удалось связаться с прокси" + if (detail.isBlank()) "" else ": $detail")
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Проверяет Tavily account usage с того же устройства и сетевого маршрута.
     * GET /usage использует Bearer auth; результат нужен только для диагностики 403.
     */
    private fun probeUsage(key: String): String {
        val connection = URL(URL_USAGE).openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setRequestProperty("User-Agent", "Zhorik-Android/0.5.5")
            val code = connection.responseCode
            val body = readBody(connection, error = code !in 200..299)
            val headers = listOf(
                "server" to connection.getHeaderField("server"),
                "x-cache" to connection.getHeaderField("x-cache"),
                "via" to connection.getHeaderField("via"),
                "x-amz-cf-id" to connection.getHeaderField("x-amz-cf-id"),
                "content-type" to connection.getHeaderField("content-type"),
            ).mapNotNull { (name, value) ->
                value?.takeIf { it.isNotBlank() }?.let { "$name=$it" }
            }.joinToString("; ")
            val safeBody = body
                .replace(key, "[секрет скрыт]")
                .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [секрет скрыт]")
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .trim()
                .take(160)
            return buildString {
                append("HTTP ").append(code)
                if (headers.isNotBlank()) append("; headers: ").append(headers)
                if (safeBody.isNotBlank()) append("; body[0..160]: ").append(safeBody)
            }
        } catch (e: Exception) {
            val detail = e.message.orEmpty()
                .replace(key, "[секрет скрыт]")
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .take(120)
            return "ошибка соединения" + if (detail.isBlank()) "" else ": $detail"
        } finally {
            connection.disconnect()
        }
    }

    private fun request(key: String, query: String): SearchResult =
        requestInternal(key, query)

    private fun requestKeyless(query: String): SearchResult =
        requestInternal(null, query)

    private fun requestLegacyBodyAuth(key: String, query: String): SearchResult =
        requestInternal(key, query, legacyBodyAuth = true)

    private fun requestInternal(
        key: String?,
        query: String,
        legacyBodyAuth: Boolean = false,
    ): SearchResult {
        val requestSpec = buildTavilySearchRequest(key, query, legacyBodyAuth)
        val body = requestSpec.body
        val connection = URL(URL_SEARCH).openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            requestSpec.authorization?.let { connection.setRequestProperty("Authorization", it) }
            if (requestSpec.keyless) {
                connection.setRequestProperty("X-Tavily-Access-Mode", "keyless")
            }
            connection.setRequestProperty("User-Agent", "Zhorik-Android/0.5.6")
            connection.setRequestProperty("X-Client-Source", "zhorik-android")
            // Prefer Bearer. Legacy body auth is enabled only as a 403 recovery for older dev keys.
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = readBody(connection, error = true)
                val contentType = connection.getHeaderField("content-type")
                val server = connection.getHeaderField("server")
                val xCache = connection.getHeaderField("x-cache")
                val via = connection.getHeaderField("via")
                val cfRay = connection.getHeaderField("cf-ray")
                val cfId = connection.getHeaderField("x-amz-cf-id")
                    ?: extractCloudFrontRequestId(errorBody)
                val cloudFront = isCloudFrontErrorPage(errorBody) ||
                    xCache?.contains("cloudfront", true) == true
                return SearchResult.Failure(
                    errorText(
                        code, errorBody, key.orEmpty(), cfId, xCache, server, cloudFront,
                        contentType, via, cfRay,
                    )
                )
            }
            return parseSearchResponse(readBody(connection, error = false))
        } finally {
            connection.disconnect()
        }
    }

    /** Официальный удалённый Tavily MCP. Он выполняет поиск на стороне Tavily, а не с IP телефона. */
    private fun searchViaMcp(key: String, query: String): SearchResult {
        var sessionId: String? = null
        val initialize = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "initialize")
            .put("params", JSONObject()
                .put("protocolVersion", MCP_PROTOCOL_VERSION)
                .put("capabilities", JSONObject())
                .put("clientInfo", JSONObject().put("name", "zhorik-android").put("version", "0.5.5")))
        val initialized = postMcp(key, initialize, null)
        sessionId = initialized.second
        val initResponse = parseMcpJsonRpcResponse(initialized.first)
        val initError = initResponse?.optJSONObject("error")
        if (initError != null) {
            return SearchResult.Failure("MCP initialize: " + initError.optString("message", "ошибка протокола"))
        }

        val notification = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "notifications/initialized")
        postMcp(key, notification, sessionId)

        val call = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 2)
            .put("method", "tools/call")
            .put("params", JSONObject()
                .put("name", "tavily_search")
                .put("arguments", JSONObject()
                    .put("query", query)
                    .put("search_depth", "basic")
                    .put("max_results", 5)
                    .put("include_raw_content", true)
                    .put("include_answer", false)))
        val toolResponse = postMcp(key, call, sessionId)
        val rpc = parseMcpJsonRpcResponse(toolResponse.first)
            ?: return SearchResult.Failure("MCP вернул пустой или непонятный ответ")
        rpc.optJSONObject("error")?.let {
            return SearchResult.Failure("MCP: " + it.optString("message", "ошибка вызова поиска"))
        }
        val hits = parseMcpSearchHits(rpc)
        return if (hits.isEmpty()) {
            val content = rpc.optJSONObject("result")?.optJSONArray("content")
            val errorText = content?.optJSONObject(0)?.optString("text").orEmpty()
            SearchResult.Failure(errorText.take(180).ifBlank { "MCP не вернул результаты поиска" })
        } else {
            SearchResult.Success(hits)
        }
    }

    private fun postMcp(
        key: String,
        payload: JSONObject,
        sessionId: String?,
    ): Pair<String, String?> {
        val encodedKey = URLEncoder.encode(key, Charsets.UTF_8.name())
        val endpoint = URL(MCP_URL + "?tavilyApiKey=" + encodedKey)
        val connection = endpoint.openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json, text/event-stream")
            // Tavily documents tavilyApiKey query-parameter authentication as an alternative.
            // The protocol version header is only valid after initialize succeeds.
            if (payload.optString("method") != "initialize") {
                connection.setRequestProperty("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
            }
            connection.setRequestProperty("User-Agent", "Zhorik-Android/0.5.5")
            sessionId?.let { connection.setRequestProperty("MCP-Session-Id", it) }
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val response = readBody(connection, error = code !in 200..299)
            if (code !in 200..299) {
                val stage = payload.optString("method").ifBlank { "notification" }
                val headers = listOf(
                    "server" to connection.getHeaderField("server"),
                    "x-cache" to connection.getHeaderField("x-cache"),
                    "via" to connection.getHeaderField("via"),
                    "x-amzn-requestid" to connection.getHeaderField("x-amzn-requestid"),
                    "x-amz-cf-id" to connection.getHeaderField("x-amz-cf-id"),
                    "date" to connection.getHeaderField("date"),
                ).mapNotNull { (name, value) ->
                    value?.takeIf { it.isNotBlank() }?.let { "$name=$it" }
                }.joinToString("; ")
                val safeBody = response
                    .replace(key, "[секрет скрыт]")
                    .replace(Regex("(?i)tavilyApiKey=[^&\\s]+"), "tavilyApiKey=[секрет скрыт]")
                    .replace(Regex("[\\r\\n\\t]+"), " ")
                    .take(160)
                throw IOException(
                    "Tavily MCP $stage HTTP $code" +
                        (if (headers.isBlank()) "" else " [$headers]") +
                        (if (safeBody.isBlank()) "" else ": $safeBody")
                )
            }
            return response to connection.getHeaderField("MCP-Session-Id")
                .let { newId -> newId ?: sessionId }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseSearchResponse(raw: String): SearchResult {
        val results = JSONObject(raw).optJSONArray("results") ?: JSONArray()
        val hits = (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val url = item.optString("url")
            if (url.isBlank()) return@mapNotNull null
            SearchHit(
                title = item.optString("title"),
                url = url,
                published = item.optString("published_date"),
                text = item.optString("raw_content").ifBlank { item.optString("content") }.take(MAX_PAGE_CHARS),
            )
        }
        return if (hits.isEmpty()) SearchResult.Failure("поиск ничего не нашёл") else SearchResult.Success(hits)
    }

    private fun readBody(connection: HttpsURLConnection, error: Boolean): String {
        val stream = if (error) connection.errorStream else connection.inputStream
        if (stream == null) return ""
        return stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            var remaining = MAX_RESPONSE_BYTES
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (count < 0) break
                output.write(buffer, 0, count)
                remaining -= count
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    private fun errorText(
        code: Int,
        rawBody: String,
        key: String,
        requestId: String?,
        xCache: String?,
        server: String?,
        cloudFront: Boolean,
        contentType: String?,
        via: String?,
        cfRay: String?,
    ): String {
        val htmlError = isHtmlErrorPage(rawBody, contentType)
        val reason = if (cloudFront) {
            buildString {
                append("запрос заблокирован на уровне CloudFront")
                requestId?.takeIf { it.isNotBlank() }?.let { append("; Request ID: ").append(it) }
                xCache?.takeIf { it.isNotBlank() }?.let { append("; X-Cache: ").append(it) }
                server?.takeIf { it.isNotBlank() }?.let { append("; Server: ").append(it) }
            }
        } else {
            extractTavilyErrorReason(rawBody)
                .let { if (key.isBlank()) it else it.replace(key, "[секрет скрыт]") }
                .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [секрет скрыт]")
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .trim()
        }.take(MAX_ERROR_CHARS)
        val label = when {
            code == 403 && cloudFront -> "403: запрос отклонён CloudFront"
            code == 403 && htmlError -> "403: получена HTML-страница отказа (вероятен WAF/прокси)"
            code == 403 -> "403: API вернул отказ (проверьте ключ и права тарифа)"
            code == 401 -> "ключ Tavily не принят"
            code == 429 -> "слишком много запросов к поиску"
            code == 432 || code == 433 -> "закончился лимит Tavily"
            else -> "ошибка сервиса поиска"
        }
        val safePreview = rawBody
            .let { if (key.isBlank()) it else it.replace(key, "[секрет скрыт]") }
            .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [секрет скрыт]")
            .replace(Regex("""(?i)("?api_key"?\s*[:=]\s*"?)[^",&}\s]+"""), "$1[секрет скрыт]")
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .trim()
            .take(200)
        val headers = listOf(
            "Content-Type" to contentType,
            "Server" to server,
            "X-Cache" to xCache,
            "Via" to via,
            "CF-Ray" to cfRay,
            "X-Amz-Cf-Id" to requestId,
        ).mapNotNull { (name, value) ->
            value?.takeIf { it.isNotBlank() }?.let { "$name=$it" }
        }.joinToString("; ")
        return buildString {
            append("$label (HTTP $code)")
            if (headers.isNotBlank()) append("; headers: ").append(headers)
            if (reason.isNotBlank()) append("; reason: ").append(reason)
            if (safePreview.isNotBlank()) append("; body[0..200]: ").append(safePreview)
        }
    }

    private companion object {
        const val URL_SEARCH = "https://api.tavily.com/search"
        const val URL_USAGE = "https://api.tavily.com/usage"
        const val MCP_URL = "https://mcp.tavily.com/mcp/"
        const val MCP_PROTOCOL_VERSION = "2025-03-26"
        const val MAX_RESULTS = 4
        const val MAX_ERROR_CHARS = 300
        const val MAX_RESPONSE_BYTES = 1_048_576
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 45_000
    }
}
