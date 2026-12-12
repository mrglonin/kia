package kia.app.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kia.app.core.settings.AppSettings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Журнал вылетов: сохраняет место ошибки в коде и отправляет его на сервер поддержки.
 * Не содержит адресов, названий треков, координат, номера адаптера и журналов приложения.
 */
object CrashReports {
    private const val TAG = "KiaCrash"
    private const val DIR = "crash-reports"
    private const val MAX_FILES = 5
    private const val MAX_LINES = 90
    private const val MAX_FRAMES = 18
    private const val MAX_LINE = 150
    private const val REPEAT_MS = 24 * 60 * 60 * 1000L
    /** Если Kia падает сразу после запуска, следующий запуск отправить отчёт не успеет. */
    private const val STARTUP_MS = 20_000L
    private const val SEND_WAIT_MS = 4_000L

    private val startedAt = System.nanoTime()
    private val handling = AtomicBoolean()
    private val sending = AtomicBoolean()
    @Volatile private var app: Context? = null

    fun install(context: Context) {
        app = context
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (handling.compareAndSet(false, true)) onCrash(context, thread, error)
            } catch (failure: Throwable) {
                Log.e(TAG, "Crash report failed", failure)
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
        sendPending(context, 3_000L)
    }

    /** Сбой второстепенной части: приложение работает дальше, но отчёт о сбое остаётся. */
    fun handled(part: String, error: Throwable) {
        Log.e(TAG, "Part failed: $part", error)
        val context = app ?: return
        try {
            if (save(context, "handled part=$part", error)) sendPending(context, 0L)
        } catch (failure: Throwable) {
            Log.e(TAG, "Crash report failed", failure)
        }
    }

    private fun onCrash(context: Context, thread: Thread, error: Throwable) {
        val uptime = (System.nanoTime() - startedAt) / 1_000_000L
        val where = if (thread === context.mainLooper.thread) "main" else "background"
        if (!save(context, "crash thread=$where uptime_ms=$uptime", error) || uptime > STARTUP_MS) return
        sendPending(context, 0L)?.join(SEND_WAIT_MS)
    }

    /** Память устройства доступна и до первой разблокировки: Kia может запуститься раньше неё. */
    private fun dir(context: Context) = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, DIR)

    @Synchronized
    private fun save(context: Context, title: String, error: Throwable): Boolean {
        val lines = describe(title, error)
        val version = appVersion(context)
        val root = dir(context)
        root.mkdirs()
        // Одна и та же ошибка той же версии — не чаще раза в сутки.
        val key = Integer.toHexString((version + lines.drop(1).joinToString()).hashCode())
        val mark = File(root, "$key.seen")
        val age = System.currentTimeMillis() - mark.lastModified()
        if (mark.exists() && age in 0 until REPEAT_MS) return false
        val pending = pending(root)
        if (pending.size >= MAX_FILES) pending.first().delete()
        val device = "device model=${ascii(Build.MANUFACTURER)} ${ascii(Build.MODEL)} android=${ascii(Build.VERSION.RELEASE)}"
        val id = UUID.randomUUID().toString()
        val body = report(id, version, Build.VERSION.SDK_INT, listOf(device) + lines).toString()
        val part = File(root, "$id.part")
        part.writeText(body)
        if (!part.renameTo(File(root, "$id.json"))) return false
        mark.writeText("")
        root.listFiles { file -> file.name.endsWith(".seen") }.orEmpty()
            .sortedBy { it.lastModified() }.dropLast(20).forEach { it.delete() }
        return true
    }

    private fun pending(root: File) =
        root.listFiles { file -> file.name.endsWith(".json") }.orEmpty().sortedBy { it.lastModified() }

    private fun sendPending(context: Context, delayMs: Long): Thread? {
        if (!sending.compareAndSet(false, true)) return null
        return Thread({
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
                val files = pending(dir(context))
                if (files.isEmpty()) return@Thread
                if (!AppSettings.crashReportsEnabled(context)) {
                    files.forEach { it.delete() }
                    return@Thread
                }
                for (file in files) {
                    try {
                        SupportReportClient.send(file.nameWithoutExtension, file.readBytes())
                        file.delete()
                    } catch (failure: ReportFailure) {
                        if (!failure.retryable) file.delete()
                        Log.w(TAG, "Crash report rejected: ${failure.message}")
                        if (failure.retryable) break
                    }
                }
            } catch (failure: Throwable) {
                // Нет сети или память ещё заблокирована: отчёт останется до следующего запуска.
                Log.w(TAG, "Crash report postponed: ${failure.javaClass.simpleName}")
            } finally {
                sending.set(false)
            }
        }, "kia-crash-report").apply { isDaemon = true; start() }
    }

    private fun appVersion(context: Context): String = try {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${ascii(info.versionName)} (${info.longVersionCode})"
    } catch (_: Exception) { "unknown (0)" }

    /** Те же поля, что у ручного отчёта в поддержку: сервер принимает один формат. */
    internal fun report(id: String, appVersion: String, api: Int, lines: List<String>): JSONObject =
        JSONObject().put("schema", 1).put("id", id).put("topic", "general")
            .put("adapter_uid", JSONObject.NULL).put("firmware", JSONObject.NULL)
            .put("app_version", appVersion).put("android_api", api).put("usb_connected", false)
            .put("media_playing", false).put("nav_active", false)
            .put("events", JSONArray().apply { lines.forEach { put(it) } })

    internal fun describe(title: String, error: Throwable): List<String> {
        val out = ArrayList<String>()
        out += ascii(title)
        val seen = HashSet<Throwable>()
        var current: Throwable? = error
        while (current != null && seen.add(current) && out.size < MAX_LINES) {
            val text = safeMessage(current)
            out += ascii((if (seen.size == 1) "error " else "cause ") + current.javaClass.name + if (text.isEmpty()) "" else ": $text")
            for (frame in current.stackTrace.take(MAX_FRAMES)) {
                out += ascii("at ${frame.className}.${frame.methodName}:${frame.lineNumber}")
            }
            current = current.cause
        }
        return out.take(MAX_LINES)
    }

    /** Текст берём только у ошибок, которые пишет сама система: в остальных могут быть данные пользователя. */
    private fun safeMessage(error: Throwable): String = when (error) {
        is LinkageError, is NullPointerException, is ClassCastException -> error.message.orEmpty()
        else -> ""
    }

    private fun ascii(value: String?): String =
        value.orEmpty().map { if (it in ' '..'~') it else '?' }.joinToString("").take(MAX_LINE)
}
