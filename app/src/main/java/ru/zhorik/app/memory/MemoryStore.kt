package ru.zhorik.app.memory

/** История и долговременная память. Реализация на Room — этап 6. */
interface MemoryStore {
    suspend fun remember(fact: String)
    suspend fun findRelevant(query: String, limit: Int): List<String>
    suspend fun forget(id: Long)
    suspend fun clearAll()
}
