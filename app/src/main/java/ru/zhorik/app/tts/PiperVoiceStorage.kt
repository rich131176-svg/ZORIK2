package ru.zhorik.app.tts

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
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

    /**
     * Скачивает и распаковывает голос. Возвращает null при успехе, иначе понятное сообщение
     * (в конце — техническая причина, чтобы ошибку можно было диагностировать).
     * [onProgress] получает (скачано байт, всего байт или -1), примерно раз в мегабайт.
     */
    fun install(
        voice: PiperVoice,
        isActive: () -> Boolean,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): String? {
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
            val total = conn.contentLengthLong
            val canonicalTmp = tmp.apply { mkdirs() }.canonicalPath
            val counted = ProgressInputStream(conn.inputStream) { done -> onProgress(done, total) }
            counted.buffered().use { raw ->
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
            return "Не удалось скачать голос «${voice.title}». Проверьте интернет и свободное место на телефоне. (${e.javaClass.simpleName}: ${e.message})"
        } catch (e: Exception) {
            return "Не удалось установить голос «${voice.title}». (${e.javaClass.simpleName}: ${e.message})"
        } catch (e: LinkageError) {
            return "Библиотека распаковки не запустилась на этом телефоне. (${e.javaClass.simpleName}: ${e.message})"
        } finally {
            conn?.disconnect()
            tmp.deleteRecursively()
        }
    }

    /** Считает прочитанные байты и сообщает о прогрессе примерно раз в мегабайт. */
    private class ProgressInputStream(inner: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(inner) {
        private var total = 0L

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) add(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) add(n.toLong())
            return n
        }

        private fun add(n: Long) {
            val before = total / 1_000_000
            total += n
            if (total / 1_000_000 != before) onBytes(total)
        }
    }
}
