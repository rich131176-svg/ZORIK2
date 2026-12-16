package ru.zhorik.app.stt

import android.content.Context
import android.os.StatFs
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Downloads optional offline barge-in models into app-private storage. */
class BargeInModelStorage(context: Context) {
    private val root = File(context.applicationContext.filesDir, "barge-in-models")
    private val tOneDir = File(root, "t-one-russian")
    private val model = File(tOneDir, "model.onnx")
    private val tokens = File(tOneDir, "tokens.txt")
    private val license = File(tOneDir, "LICENSE")
    private val silero = File(root, "silero_vad.onnx")

    data class Progress(val fileName: String, val downloadedBytes: Long, val totalBytes: Long)
    data class InstalledModels(val tOneModel: File, val tokens: File, val sileroVad: File)

    fun installed(): InstalledModels? {
        if (!isValidTOne() || !silero.isFile || silero.length() < MIN_SILERO_BYTES) return null
        return InstalledModels(model, tokens, silero)
    }

    fun requiredFreeBytes(): Long = T_ONE_MODEL_BYTES + SILERO_MIN_DOWNLOAD_BYTES + SAFETY_MARGIN_BYTES

    fun ensureInstalled(isActive: () -> Boolean, onProgress: (Progress) -> Unit = {}): Result {
        root.mkdirs()
        val free = StatFs(root.absolutePath).availableBytes
        if (free < requiredFreeBytes()) {
            return Result.Failure("Для офлайн-перебивания нужно примерно 160 МБ свободного места. Сейчас свободно ${free / 1_000_000} МБ.")
        }
        return try {
            if (!isValidTOne()) {
                tOneDir.mkdirs()
                download(T_ONE_MODEL_URL, model, T_ONE_MODEL_BYTES, T_ONE_MODEL_SHA256, isActive, onProgress)
                download(T_ONE_TOKENS_URL, tokens, T_ONE_TOKENS_BYTES, null, isActive, onProgress)
                download(T_ONE_LICENSE_URL, license, T_ONE_LICENSE_BYTES, null, isActive, onProgress)
                if (!isValidTOne()) throw IllegalStateException("Файлы T-one не прошли проверку целостности.")
            }
            if (!silero.isFile || silero.length() < MIN_SILERO_BYTES) {
                download(SILERO_URL, silero, null, null, isActive, onProgress)
                if (silero.length() < MIN_SILERO_BYTES) throw IllegalStateException("Файл Silero VAD слишком мал или повреждён.")
            }
            Result.Success(InstalledModels(model, tokens, silero))
        } catch (e: InterruptedException) {
            Result.Failure("Загрузка моделей остановлена.")
        } catch (e: Exception) {
            Result.Failure("Не удалось подготовить модели перебивания: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun isValidTOne(): Boolean =
        model.isFile && model.length() == T_ONE_MODEL_BYTES &&
            sha256(model) == T_ONE_MODEL_SHA256 &&
            tokens.isFile && tokens.length() == T_ONE_TOKENS_BYTES &&
            license.isFile && license.length() == T_ONE_LICENSE_BYTES

    private fun download(
        url: String,
        destination: File,
        expectedBytes: Long?,
        expectedSha256: String?,
        isActive: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ) {
        if (!isActive()) throw InterruptedException()
        destination.parentFile?.mkdirs()
        val part = File(destination.parentFile, destination.name + ".part")
        part.delete()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Zhorik-Android")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IllegalStateException("Сервер загрузки ответил HTTP $code.")
            val total = connection.contentLengthLong
            if (expectedBytes != null && total > 0 && total != expectedBytes) {
                throw IllegalStateException("Размер файла не совпадает с ожидаемым.")
            }
            var done = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(part).buffered().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var lastReport = 0L
                    while (true) {
                        if (!isActive()) throw InterruptedException()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        if (done - lastReport >= PROGRESS_INTERVAL_BYTES) {
                            onProgress(Progress(destination.name, done, if (total > 0) total else expectedBytes ?: -1L))
                            lastReport = done
                        }
                    }
                    output.flush()
                }
            }
            if (expectedBytes != null && done != expectedBytes) throw IllegalStateException("Загружено $done байт вместо $expectedBytes.")
            if (done < MIN_FILE_BYTES) throw IllegalStateException("Скачанный файл пустой или неполный.")
            if (expectedSha256 != null && sha256(part) != expectedSha256) throw IllegalStateException("SHA-256 файла не совпал.")
            if (destination.exists() && !destination.delete()) throw IllegalStateException("Не удалось заменить старый файл.")
            if (!part.renameTo(destination)) throw IllegalStateException("Не удалось сохранить загруженный файл.")
            onProgress(Progress(destination.name, done, if (total > 0) total else expectedBytes ?: done))
        } finally {
            connection.disconnect()
            part.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    sealed class Result {
        data class Success(val models: InstalledModels) : Result()
        data class Failure(val message: String) : Result()
    }

    companion object {
        private const val T_ONE_MODEL_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-t-one-russian-2025-09-08/resolve/main/model.onnx"
        private const val T_ONE_TOKENS_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-t-one-russian-2025-09-08/resolve/main/tokens.txt"
        private const val T_ONE_LICENSE_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-t-one-russian-2025-09-08/resolve/main/LICENSE"
        private const val SILERO_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
        private const val T_ONE_MODEL_BYTES = 144_193_702L
        private const val T_ONE_TOKENS_BYTES = 202L
        private const val T_ONE_LICENSE_BYTES = 553L
        private const val T_ONE_MODEL_SHA256 = "5ded080e2a6c86ecc11bcb0902d77524eb3e8b0844cb0c0754347f5aafb4dabc"
        private const val MIN_SILERO_BYTES = 100_000L
        private const val SILERO_MIN_DOWNLOAD_BYTES = 2_000_000L
        private const val SAFETY_MARGIN_BYTES = 16_000_000L
        private const val MIN_FILE_BYTES = 100L
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 45_000
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_INTERVAL_BYTES = 1_000_000L
    }
}
