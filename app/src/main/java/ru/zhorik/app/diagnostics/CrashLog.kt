package ru.zhorik.app.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Диагностика аварийных завершений. Без логов на компьютере пользователь видит причину прямо в приложении:
 *  - обычное исключение в коде: пишем его в файл перед падением;
 *  - сбой нативной библиотеки и прочие причины: спрашиваем у Android (с версии 11),
 *    для нативного сбоя достаём из дампа системы имена библиотек и сообщение об остановке.
 * Секреты в отчёт не попадают: только тип исключения, его текст и несколько строк.
 */
object CrashLog {

    private const val FILE_NAME = "last-crash.txt"
    private const val PREFS = "diagnostics"
    private const val KEY_LAST_EXIT_TS = "last_exit_ts"

    /** Вызывать как можно раньше при запуске. */
    fun install(context: Context) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText(describe(error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Текст об аварийном завершении прошлого запуска (один раз) или null. */
    fun takeReport(context: Context): String? {
        val app = context.applicationContext
        val file = File(app.filesDir, FILE_NAME)
        val java = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        if (java != null) {
            runCatching { file.delete() }
            markExitSeen(app)
            return "Прошлый запуск упал с ошибкой:\n$java"
        }
        return exitInfoReport(app)
    }

    private fun describe(error: Throwable): String {
        val sb = StringBuilder()
        sb.append(error.javaClass.name).append(": ").append(error.message.orEmpty().take(300)).append('\n')
        error.stackTrace.take(8).forEach { sb.append("  ").append(it).append('\n') }
        error.cause?.let { c ->
            sb.append("Причина: ").append(c.javaClass.name).append(": ").append(c.message.orEmpty().take(300)).append('\n')
            c.stackTrace.take(5).forEach { sb.append("  ").append(it).append('\n') }
        }
        return sb.toString()
    }

    private fun exitInfoReport(app: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val am = app.getSystemService(ActivityManager::class.java) ?: return null
        val last = runCatching { am.getHistoricalProcessExitReasons(app.packageName, 0, 1) }
            .getOrNull()?.firstOrNull() ?: return null
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (last.timestamp <= prefs.getLong(KEY_LAST_EXIT_TS, 0L)) return null
        prefs.edit().putLong(KEY_LAST_EXIT_TS, last.timestamp).apply()
        val reason = when (last.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "сбой нативной библиотеки (не ошибка Kotlin-кода)"
            ApplicationExitInfo.REASON_CRASH -> "ошибка в коде"
            ApplicationExitInfo.REASON_ANR -> "приложение зависло (ANR)"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "системе не хватило памяти"
            ApplicationExitInfo.REASON_SIGNALED -> "процесс убит сигналом системы"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "ошибка при запуске"
            else -> return null
        }
        val desc = last.description.orEmpty().take(300)
        val trace = if (last.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) tombstoneHint(last) else null
        return "Прошлый запуск завершился аварийно: $reason." +
            (if (desc.isNotEmpty()) "\nПодробности: $desc" else "") +
            (if (trace != null) "\nСледы сбоя:\n$trace" else "")
    }

    /**
     * Для нативного сбоя Android отдаёт дамп (tombstone) в бинарном формате. Разбирать его полностью не нужно:
     * достаточно вытащить текстовые куски — имена библиотек в стеке и сообщение abort.
     */
    private fun tombstoneHint(info: ApplicationExitInfo): String? {
        val bytes = runCatching { info.traceInputStream?.use { it.readBytes() } }.getOrNull() ?: return null
        val text = String(bytes, Charsets.ISO_8859_1)
        val keys = listOf(".so", "abort", "signal", "sig", "what()", "exception", "ort", "sherpa", "espeak", "assert", "fault")
        val found = Regex("[\\x20-\\x7E]{6,}").findAll(text)
            .map { it.value.trim() }
            .filter { s -> keys.any { s.contains(it, ignoreCase = true) } }
            .distinct()
            .take(16)
            .toList()
        return if (found.isEmpty()) null else found.joinToString("\n") { it.take(140) }
    }

    private fun markExitSeen(app: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val am = app.getSystemService(ActivityManager::class.java) ?: return
        val last = runCatching { am.getHistoricalProcessExitReasons(app.packageName, 0, 1) }
            .getOrNull()?.firstOrNull() ?: return
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_EXIT_TS, last.timestamp).apply()
    }
}
