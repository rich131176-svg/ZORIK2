package ru.zhorik.app.ai.gigachat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import ru.zhorik.app.ai.AiError
import ru.zhorik.app.ai.AiProvider
import ru.zhorik.app.ai.AiResult
import ru.zhorik.app.ai.ChatMessage
import ru.zhorik.app.ai.Role
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory

/**
 * GigaChat API для физических лиц (scope GIGACHAT_API_PERS).
 * Адреса сверены с официальной документацией на 13.12.2026.
 * Секреты нигде не логируются. Запросы идут строго по одному (лимит тарифа физлиц).
 */
class GigaChatProvider(
    private val keyProvider: () -> String?,
    socketFactoryProvider: () -> SSLSocketFactory,
) : AiProvider {

    override val id = "gigachat"
    override val displayName = "GigaChat"

    private val socketFactory by lazy(socketFactoryProvider)
    private val mutex = Mutex()
    private var token: String? = null
    private var tokenExpiresAtMs = 0L

    override suspend fun reply(history: List<ChatMessage>): AiResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            guarded {
                val authKey = requireKey()
                var response = chat(ensureToken(authKey, force = false), history)
                if (response.code == 401) {
                    // Токен мог протухнуть раньше срока: получаем новый и повторяем ОДИН раз (401 значит, что запрос не обработан).
                    token = null
                    response = chat(ensureToken(authKey, force = true), history)
                }
                if (response.code !in 200..299) throw statusError(response.code, authStage = false)
                val text = try {
                    JSONObject(response.body)
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .optString("content", "")
                } catch (e: JSONException) {
                    throw GigaChatException(AiError.UNKNOWN, "Не удалось разобрать ответ GigaChat.")
                }
                if (text.isBlank()) throw GigaChatException(AiError.UNKNOWN, "GigaChat вернул пустой ответ.")
                AiResult.Success(text)
            }
        }
    }

    /** Проверка ключа без расхода токенов модели: только получение токена доступа. */
    suspend fun checkAuth(): AiResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            guarded {
                ensureToken(requireKey(), force = true)
                AiResult.Success("ok")
            }
        }
    }

    private fun guarded(block: () -> AiResult): AiResult =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: GigaChatException) {
            AiResult.Failure(e.kind, e.message ?: "Ошибка GigaChat.")
        } catch (e: SSLException) {
            AiResult.Failure(
                AiError.NETWORK,
                "Не удалось проверить сертификат сервера. Проверьте, что сертификат Минцифры добавлен в приложение (папка assets/certs).",
            )
        } catch (e: UnknownHostException) {
            AiResult.Failure(AiError.NETWORK, "Нет соединения с интернетом или адрес GigaChat недоступен.")
        } catch (e: SocketTimeoutException) {
            AiResult.Failure(AiError.NETWORK, "GigaChat не ответил вовремя. Попробуйте ещё раз.")
        } catch (e: IOException) {
            AiResult.Failure(AiError.NETWORK, "Ошибка сети при обращении к GigaChat.")
        }

    private fun requireKey(): String {
        val key = keyProvider()?.trim().orEmpty()
        if (key.isEmpty()) {
            throw GigaChatException(AiError.AUTH, "Ключ GigaChat не задан. Откройте настройки и вставьте ключ авторизации.")
        }
        return key
    }

    private fun ensureToken(authKey: String, force: Boolean): String {
        val current = token
        if (!force && current != null && System.currentTimeMillis() < tokenExpiresAtMs - TOKEN_MARGIN_MS) {
            return current
        }
        val response = post(
            url = AUTH_URL,
            headers = mapOf(
                "Content-Type" to "application/x-www-form-urlencoded",
                "Accept" to "application/json",
                "RqUID" to UUID.randomUUID().toString(),
                "Authorization" to "Basic $authKey",
            ),
            body = "scope=$SCOPE",
        )
        if (response.code !in 200..299) throw statusError(response.code, authStage = true)
        try {
            val json = JSONObject(response.body)
            val newToken = json.getString("access_token")
            val expires = json.optLong("expires_at", 0L)
            tokenExpiresAtMs = when {
                expires <= 0L -> System.currentTimeMillis() + DEFAULT_TOKEN_LIFETIME_MS
                expires < 100_000_000_000L -> expires * 1000 // секунды
                else -> expires // миллисекунды
            }
            token = newToken
            return newToken
        } catch (e: JSONException) {
            throw GigaChatException(AiError.UNKNOWN, "Не удалось разобрать ответ сервера авторизации.")
        }
    }

    private fun chat(accessToken: String, history: List<ChatMessage>): HttpResult {
        val messages = JSONArray()
        history.forEach { message ->
            messages.put(JSONObject().put("role", roleName(message.role)).put("content", message.text))
        }
        val body = JSONObject()
            .put("model", MODEL)
            .put("messages", messages)
            .put("stream", false)
            .toString()
        return post(
            url = CHAT_URL,
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json",
                "Authorization" to "Bearer $accessToken",
            ),
            body = body,
        )
    }

    private fun roleName(role: Role) = when (role) {
        Role.SYSTEM -> "system"
        Role.USER -> "user"
        Role.ASSISTANT -> "assistant"
    }

    private fun post(url: String, headers: Map<String, String>, body: String): HttpResult {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.sslSocketFactory = socketFactory
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            // Без User-Agent api.giga.chat может отвечать 403 (описано в официальной документации).
            connection.setRequestProperty("User-Agent", USER_AGENT)
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return HttpResult(code, text)
        } finally {
            connection.disconnect()
        }
    }

    private fun statusError(code: Int, authStage: Boolean): GigaChatException = when (code) {
        400, 422 ->
            if (authStage) {
                GigaChatException(AiError.AUTH, "Сервис не принял ключ (код $code). Проверьте, что ключ скопирован целиком и выдан для физических лиц.")
            } else {
                GigaChatException(AiError.UNKNOWN, "Сервис отклонил запрос (код $code).")
            }
        401 -> GigaChatException(AiError.AUTH, "Ключ не принят (401). Вставьте ключ заново в настройках.")
        402 -> GigaChatException(
            AiError.QUOTA,
            "Закончились токены GigaChat (402). Приложение ничего не покупает само: пополнение только в вашем кабинете.",
        )
        403 -> GigaChatException(AiError.AUTH, "Доступ запрещён (403). Возможно, ключ выдан для другой версии API.")
        404 -> GigaChatException(AiError.UNKNOWN, "Модель не найдена (404).")
        408 -> GigaChatException(AiError.NETWORK, "Сервис не ответил вовремя (408).")
        429 -> GigaChatException(AiError.RATE_LIMIT, "Слишком много запросов (429). Подождите немного.")
        in 500..599 -> GigaChatException(AiError.UNAVAILABLE, "Сервис GigaChat временно недоступен (код $code).")
        else -> GigaChatException(AiError.UNKNOWN, "Неожиданный ответ сервиса (код $code).")
    }

    private class HttpResult(val code: Int, val body: String)

    private class GigaChatException(val kind: AiError, message: String) : Exception(message)

    private companion object {
        const val AUTH_URL = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth"
        const val CHAT_URL = "https://api.giga.chat/v1/chat/completions"
        const val SCOPE = "GIGACHAT_API_PERS"
        const val MODEL = "GigaChat-2"
        const val USER_AGENT = "Zhorik/0.2"
        const val TOKEN_MARGIN_MS = 60_000L
        const val DEFAULT_TOKEN_LIFETIME_MS = 25 * 60_000L
    }
}
