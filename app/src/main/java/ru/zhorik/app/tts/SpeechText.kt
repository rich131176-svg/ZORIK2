package ru.zhorik.app.tts

/** Подготовка текста ответа к озвучке: без разметки, ссылок и кода, нарезка на куски. */
object SpeechText {
    private val codeBlock = Regex("```[\\s\\S]*?```")
    private val url = Regex("https?://\\S+")
    private val bullet = Regex("(?m)^[ \t]*[-•*][ \t]+")
    private val markup = Regex("[*#`~|]+")
    private val softBreak = Regex("([^.!?:;,…\\s])[ \t]*\\n+[ \t]*")
    private val anyBreak = Regex("\\s*\\n+\\s*")
    private val spaces = Regex("[ \t]{2,}")
    private val sentenceEnd = Regex("(?<=[.!?…])\\s+")

    fun clean(text: String): String = text
        .replace(codeBlock, " Здесь пример кода, он есть на экране. ")
        .replace(url, " ссылка ")
        .replace(bullet, "")
        .replace(markup, "")
        .replace(softBreak, "\$1. ")
        .replace(anyBreak, " ")
        .replace(spaces, " ")
        .trim()

    /** Режет текст по предложениям на куски не длиннее [maxLen] (у Android-движков есть предел длины). */
    fun split(text: String, maxLen: Int = 800): List<String> {
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<String>()
        val cur = StringBuilder()

        fun flush() {
            if (cur.isNotBlank()) out.add(cur.toString().trim())
            cur.setLength(0)
        }

        for (sentence in text.trim().split(sentenceEnd)) {
            if (sentence.length > maxLen) {
                flush()
                var rest = sentence
                while (rest.length > maxLen) {
                    val space = rest.lastIndexOf(' ', maxLen)
                    val cut = if (space <= 0) maxLen else space
                    out.add(rest.substring(0, cut).trim())
                    rest = rest.substring(cut).trim()
                }
                if (rest.isNotEmpty()) cur.append(rest)
            } else if (cur.length + sentence.length + 1 > maxLen) {
                flush()
                cur.append(sentence)
            } else {
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(sentence)
            }
        }
        flush()
        return out
    }
}
