package ru.zhorik.app.tts

/** Мужские русские голоса Piper. Архивы лежат в официальных релизах sherpa-onnx (раздел tts-models). */
enum class PiperVoice(val id: String, val title: String, val archive: String) {
    DENIS("piper-denis", "Денис", "vits-piper-ru_RU-denis-medium"),
    DMITRI("piper-dmitri", "Дмитрий", "vits-piper-ru_RU-dmitri-medium"),
    RUSLAN("piper-ruslan", "Руслан", "vits-piper-ru_RU-ruslan-medium");

    val downloadUrl: String
        get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$archive.tar.bz2"

    companion object {
        fun byId(id: String?): PiperVoice = entries.firstOrNull { it.id == id } ?: DENIS
    }
}
