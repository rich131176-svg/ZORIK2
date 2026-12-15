package ru.zhorik.app.stt

/**
 * Последний предохранитель от распознавания собственной озвучки.
 *
 * Сравнивает распознанную фразу с текстом, который Жорик сейчас произносит.
 * Это дополнительная проверка, а не замена AEC/NS и VAD: короткие совпадения
 * намеренно не считаются эхом, чтобы не отбрасывать обычные реплики вроде «да».
 */
object TtsEchoGuard {

    fun normalize(text: String): String = text
        .lowercase()
        .replace('ё', 'е')
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    fun isLikelyEcho(recognizedText: String, currentTtsText: String): Boolean {
        val recognized = normalize(recognizedText)
        val spoken = normalize(currentTtsText)
        if (recognized.isBlank() || spoken.isBlank()) return false

        val recognizedTokens = recognized.split(' ').filter(String::isNotBlank).toSet()
        val spokenTokens = spoken.split(' ').filter(String::isNotBlank).toSet()

        // Одно- и двухсловные ответы слишком часто совпадают случайно.
        if (recognizedTokens.size < MIN_TOKENS) return false

        if (spoken.contains(recognized)) return true

        val overlap = recognizedTokens.intersect(spokenTokens).size.toFloat()
        val similarity = overlap / maxOf(recognizedTokens.size, spokenTokens.size)
        val lengthRatio = recognized.length.toFloat() / spoken.length.coerceAtLeast(1)

        return similarity >= TOKEN_SIMILARITY && lengthRatio in MIN_LENGTH_RATIO..MAX_LENGTH_RATIO
    }

    private const val MIN_TOKENS = 3
    private const val TOKEN_SIMILARITY = 0.78f
    private const val MIN_LENGTH_RATIO = 0.55f
    private const val MAX_LENGTH_RATIO = 1.65f
}
