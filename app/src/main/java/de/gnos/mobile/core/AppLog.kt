package de.gnos.mobile.core

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dauerhaftes Debug-Protokoll fuer die Fehlersuche (z. B. Update-Haenger).
 *
 * Schreibt zusaetzlich zum Logcat in filesDir/logs/gnos-mobile.log und
 * begrenzt die Groesse durch Rotation auf eine Sicherungsdatei. Zugriff und
 * Schreiben sind threadsicher; Fehler beim Protokollieren duerfen die App
 * nie behindern.
 */
object AppLog {

    private const val LOGCAT_TAG = "gnosm"
    internal const val MAX_BYTES = 256 * 1024L
    internal const val FILE_NAME = "gnos-mobile.log"
    private const val BACKUP_SUFFIX = ".1"
    private const val MAX_MESSAGE_CHARS = 8000

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    @Volatile
    private var logFile: File? = null
    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        val dir = File(context.applicationContext.filesDir, "logs")
        initFile(File(dir, FILE_NAME))
    }

    internal fun initFile(file: File) {
        synchronized(lock) {
            try {
                file.parentFile?.mkdirs()
            } catch (_: Exception) {
                // Protokollieren darf den Start nicht verhindern
            }
            logFile = file
        }
    }

    /** Schreibt unbehandelte Ausnahmen zusaetzlich ins Protokoll und uebergibt sie weiter. */
    fun installCrashHandler() {
        synchronized(lock) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            error("Crash", "Unbehandelte Ausnahme in ${thread.name}", error)
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    fun info(tag: String, message: String) = write("I", tag, message, null)

    fun warn(tag: String, message: String, error: Throwable? = null) =
        write("W", tag, message, error)

    fun error(tag: String, message: String, error: Throwable? = null) =
        write("E", tag, message, error)

    /** Inhalt des aktuellen Protokolls inklusive der letzten Sicherung. */
    fun readText(): String {
        synchronized(lock) {
            val target = logFile ?: return ""
            return try {
                val backup = File(target.parentFile, target.name + BACKUP_SUFFIX)
                buildString {
                    if (backup.isFile) append(backup.readText(Charsets.UTF_8))
                    if (target.isFile) append(target.readText(Charsets.UTF_8))
                }
            } catch (_: Exception) {
                ""
            }
        }
    }

    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        val line = buildString {
            synchronized(lock) {
                append(timeFormat.format(Date()))
            }
            append(' ').append(level).append('/').append(tag).append(": ").append(message)
            if (error != null) {
                append(" [").append(error.javaClass.name)
                error.message?.let { append(": ").append(it) }
                append(']')
                append('\n').append(error.stackTraceToString())
            }
            append('\n')
        }
        val bounded = if (line.length > MAX_MESSAGE_CHARS) {
            line.take(MAX_MESSAGE_CHARS) + "…\n"
        } else {
            line
        }
        synchronized(lock) {
            val target = logFile
            if (target != null) {
                try {
                    rotateIfNeeded(target, bounded.toByteArray(Charsets.UTF_8).size)
                    FileOutputStream(target, true).use { out ->
                        out.write(bounded.toByteArray(Charsets.UTF_8))
                    }
                } catch (_: Exception) {
                    // Protokollieren darf die App nie stoeren
                }
            }
        }
        try {
            when (level) {
                "E" -> if (error != null) Log.e(LOGCAT_TAG, "[$tag] $message", error)
                        else Log.e(LOGCAT_TAG, "[$tag] $message")
                "W" -> if (error != null) Log.w(LOGCAT_TAG, "[$tag] $message", error)
                        else Log.w(LOGCAT_TAG, "[$tag] $message")
                else -> Log.i(LOGCAT_TAG, "[$tag] $message")
            }
        } catch (_: Throwable) {
            // Auch ohne Logcat weitermachen
        }
    }

    private fun rotateIfNeeded(target: File, incomingBytes: Int) {
        if (!target.isFile) return
        if (target.length() + incomingBytes <= MAX_BYTES) return
        val backup = File(target.parentFile, target.name + BACKUP_SUFFIX)
        try {
            if (backup.exists()) backup.delete()
        } catch (_: Exception) {
            // Falls die Sicherung nicht geloescht werden kann, bleibt sie liegen
        }
        try {
            if (!target.renameTo(backup)) {
                target.delete()
            }
        } catch (_: Exception) {
            try {
                target.delete()
            } catch (_: Exception) {
                // Dann wird notfalls weitergeschrieben
            }
        }
    }
}
