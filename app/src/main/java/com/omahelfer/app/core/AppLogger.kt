package com.omahelfer.app.core

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    private const val MAX_LOG_BYTES = 512 * 1024 // 512 KB
    private var logFile: File? = null
    private val lock = Any()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY)

    fun init(context: Context) {
        synchronized(lock) {
            val dir = File(context.filesDir, "logs")
            if (!dir.exists()) dir.mkdirs()
            logFile = File(dir, "app.log")
        }
    }

    fun info(tag: String, message: String) {
        Log.i("OmaHelfer/$tag", message)
        write("INFO", tag, message)
    }

    fun warn(tag: String, message: String) {
        Log.w("OmaHelfer/$tag", message)
        write("WARN", tag, message)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        Log.e("OmaHelfer/$tag", message, throwable)
        val extra = if (throwable != null) {
            " | ${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            ""
        }
        write("ERROR", tag, "$message$extra")
    }

    private fun write(level: String, tag: String, message: String) {
        synchronized(lock) {
            val file = logFile ?: return
            try {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val lines = file.readLines()
                    val keep = lines.takeLast(lines.size / 2)
                    file.writeText(keep.joinToString("\n") + "\n")
                }
                val timestamp = dateFormat.format(Date())
                val cleanMsg = message.replace("\n", " | ")
                file.appendText("[$timestamp] [$level] [$tag] $cleanMsg\n")
            } catch (_: Exception) {
                // Logging darf niemals die App zum Absturz bringen
            }
        }
    }

    fun readLines(errorsOnly: Boolean = false): List<String> {
        synchronized(lock) {
            val file = logFile ?: return emptyList()
            if (!file.exists()) return emptyList()
            return try {
                val all = file.readLines().reversed()
                if (errorsOnly) {
                    all.filter { it.contains("[ERROR]") || it.contains("[WARN]") }
                } else {
                    all
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            try {
                logFile?.writeText("")
            } catch (_: Exception) {
            }
        }
    }
}
