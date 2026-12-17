package ru.vasyok.app

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local-only diagnostics. Chat messages and credentials are never collected. */
object DiagnosticStore {
    private const val FILE_NAME = "absolute_diagnostics.log"
    private const val MAX_BYTES = 64 * 1024
    private const val MAX_REPORT_CHARS = 24_000
    private val lock = Any()

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is DiagnosticCrashHandler) return
        Thread.setDefaultUncaughtExceptionHandler(DiagnosticCrashHandler(app, previous))
    }

    fun record(context: Context, area: String, error: Throwable) {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        val raw = buildString {
            append(error.javaClass.simpleName)
            error.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            append("\n").append(writer)
        }
        append(context, area, raw)
    }

    fun recordMessage(context: Context, area: String, message: String) {
        append(context, area, message)
    }

    private fun append(context: Context, area: String, message: String) {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val safeArea = redact(area).take(80)
        val safeMessage = redact(message).take(8_000)
        synchronized(lock) {
            try {
                val file = File(context.filesDir, FILE_NAME)
                file.appendText("\n[$timestamp] [$safeArea]\n$safeMessage\n", Charsets.UTF_8)
                if (file.length() > MAX_BYTES) {
                    val tail = file.readText(Charsets.UTF_8).takeLast(MAX_BYTES / 2)
                    file.writeText(tail, Charsets.UTF_8)
                }
            } catch (_: Exception) { }
        }
    }

    fun buildReport(context: Context): String {
        val packageInfo = try { context.packageManager.getPackageInfo(context.packageName, 0) }
            catch (_: Exception) { null }
        val version = packageInfo?.versionName ?: "unknown"
        val log = synchronized(lock) {
            try { File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText(Charsets.UTF_8).orEmpty() }
            catch (_: Exception) { "" }
        }
        val safeLog = redact(log).takeLast(MAX_REPORT_CHARS)
        return buildString {
            appendLine("ABSOLUTE DIAGNOSTIC REPORT")
            appendLine("App: Абсолют")
            appendLine("Version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}".take(180))
            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
            appendLine()
            appendLine("Privacy: chat history, message contents, API keys and GitHub tokens are not included.")
            appendLine()
            appendLine("Recent errors:")
            append(if (safeLog.isBlank()) "Ошибок пока не записано." else safeLog)
        }
    }

    fun clear(context: Context) {
        synchronized(lock) { try { File(context.filesDir, FILE_NAME).delete() } catch (_: Exception) { } }
    }

    private fun redact(value: String): String {
        var result = value
        val patterns = listOf(
            Regex("(?i)(authorization\\s*[:=]\\s*(?:bearer\\s+)?)[^\\s,;]+") to "$1[REDACTED]",
            Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/-]{12,}") to "$1[REDACTED]",
            Regex("(?i)(api[_ -]?key\\s*[:=]\\s*)[^\\s,;]+") to "$1[REDACTED]",
            Regex("(?i)(token\\s*[:=]\\s*)[^\\s,;]+") to "$1[REDACTED]",
            Regex("github_pat_[A-Za-z0-9_]{20,}") to "[GITHUB_TOKEN]",
            Regex("gh[pousr]_[A-Za-z0-9]{20,}") to "[GITHUB_TOKEN]",
            Regex("sk-[A-Za-z0-9_-]{16,}") to "[API_KEY]"
        )
        for ((regex, replacement) in patterns) result = regex.replace(result, replacement)
        return result
    }

    private class DiagnosticCrashHandler(
        private val context: Context,
        private val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            record(context, "Необработанное исключение / crash", error)
            previous?.uncaughtException(thread, error)
        }
    }
}
