package ru.zhorik.app.tts

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Хранит файлы голосов Piper во внутренней памяти приложения и скачивает их при первом использовании. */
class PiperVoiceStorage(context: Context) {
    private val root = File(context.filesDir, "piper")

    fun dir(voice: PiperVoice) = File(root, voice.archive)

    fun isInstalled(voice: PiperVoice): Boolean {
        val d = dir(voice)
        return File(d, "tokens.txt").isFile &&
            File(d, "espeak-ng-data").isDirectory &&
            modelFile(voice) != null
    }

    fun modelFile(voice: PiperVoice): File? =
        dir(voice).listFiles { f -> f.isFile && f.name.endsWith(".onnx") }?.firstOrNull()

    /** Скачивает и распаковывает голос. Возвращает null при успехе, иначе понятное сообщение. */
    fun install(voice: PiperVoice, isActive: () -> Boolean): String? {
        if (isInstalled(voice)) return null
        root.mkdirs()
        val tmp = File(root, "tmp-${voice.archive}")
        tmp.deleteRecursively()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(voice.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return "Не удалось скачать голос «${voice.title}»: сервер ответил кодом ${conn.responseCode}."
            }
            val canonicalTmp = tmp.apply { mkdirs() }.canonicalPath
            conn.inputStream.buffered().use { raw ->
                BZip2CompressorInputStream(raw).use { bz ->
                    TarArchiveInputStream(bz).use { tar ->
                        while (true) {
                            if (!isActive()) return "Загрузка голоса остановлена."
                            val entry = tar.nextEntry ?: break
                            val out = File(tmp, entry.name)
                            if (!out.canonicalPath.startsWith(canonicalTmp)) {
                                return "Архив голоса повреждён (небезопасный путь)."
                            }
                            if (entry.isDirectory) {
                                out.mkdirs()
                            } else {
                                out.parentFile?.mkdirs()
                                out.outputStream().buffered().use { tar.copyTo(it) }
                            }
                        }
                    }
                }
            }
            val inner = File(tmp, voice.archive)
            if (!inner.isDirectory) return "Архив голоса «${voice.title}» неожиданного состава."
            dir(voice).deleteRecursively()
            if (!inner.renameTo(dir(voice))) return "Не удалось сохранить голос «${voice.title}» на телефоне."
            return if (isInstalled(voice)) null else "В архиве голоса «${voice.title}» нет нужных файлов."
        } catch (e: IOException) {
            return "Не удалось скачать голос «${voice.title}». Проверьте интернет и свободное место на телефоне."
        } finally {
            conn?.disconnect()
            tmp.deleteRecursively()
        }
    }
}
