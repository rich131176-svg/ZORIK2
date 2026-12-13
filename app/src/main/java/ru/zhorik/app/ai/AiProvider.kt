package ru.zhorik.app.ai

/** Один ИИ-провайдер (GigaChat и другие в будущем). Приложение работает только с этим интерфейсом. */
interface AiProvider {
    val id: String
    val displayName: String
    suspend fun reply(history: List<ChatMessage>): AiResult
}

enum class Role { SYSTEM, USER, ASSISTANT }

data class ChatMessage(val role: Role, val text: String)

sealed interface AiResult {
    data class Success(val text: String) : AiResult
    data class Failure(val kind: AiError, val message: String) : AiResult
}

/** QUOTA: закончились токены тарифа (HTTP 402). */
enum class AiError { AUTH, QUOTA, RATE_LIMIT, NETWORK, UNAVAILABLE, UNKNOWN }
