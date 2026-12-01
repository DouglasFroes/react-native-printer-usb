package com.usbprinter

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Logger {
    private const val FILE_NAME = "usb_printer_errors.log"
    private const val TAG = "UsbPrinterLogger"
    // Limite máximo do arquivo de log (256 KB) para evitar crescimento infinito / OOM em terminais POS
    private const val MAX_LOG_SIZE_BYTES = 256 * 1024L

    private val deviceHeader: String by lazy {
        "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) | ${Build.MANUFACTURER} ${Build.MODEL}"
    }

    @Synchronized
    fun logError(context: Context, tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.e(tag, message, throwable)
        } else {
            Log.e(tag, message)
        }

        try {
            val logFile = File(context.filesDir, FILE_NAME)
            rotateIfNeeded(logFile)
            val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

            FileWriter(logFile, true).use { writer ->
                writer.write("[$dateStr] [$deviceHeader] [$tag] ERROR: $message\n")
                if (throwable != null) {
                    val pw = PrintWriter(writer)
                    throwable.printStackTrace(pw)
                    pw.flush()
                    writer.write("\n")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write error to log file", e)
        }
    }

    private fun rotateIfNeeded(logFile: File) {
        if (!logFile.exists() || logFile.length() <= MAX_LOG_SIZE_BYTES) return
        try {
            val bytes = logFile.readBytes()
            val keepFrom = (bytes.size / 2).coerceAtLeast(0)
            // Alinha na próxima quebra de linha para não cortar uma entrada ao meio
            var startIndex = keepFrom
            while (startIndex < bytes.size && bytes[startIndex] != '\n'.code.toByte()) {
                startIndex++
            }
            if (startIndex < bytes.size) {
                startIndex++
            } else {
                startIndex = keepFrom
            }
            logFile.writeBytes(bytes.copyOfRange(startIndex, bytes.size))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to rotate log file", e)
        }
    }

    @Synchronized
    fun getErrorLogs(context: Context): String {
        return try {
            val logFile = File(context.filesDir, FILE_NAME)
            if (!logFile.exists()) {
                return ""
            }
            logFile.readText()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read error logs", e)
            "Erro ao ler os logs: ${e.message}"
        }
    }

    @Synchronized
    fun clearErrorLogs(context: Context): Boolean {
        return try {
            val logFile = File(context.filesDir, FILE_NAME)
            if (logFile.exists()) {
                logFile.delete()
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear error logs", e)
            false
        }
    }
}
