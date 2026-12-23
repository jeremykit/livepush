package com.livepush.util

import android.content.Context
import android.os.Build
import android.util.Log
import com.livepush.BuildConfig
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists uncaught exception stack traces so they can be inspected without adb.
 */
object CrashLogger {

    private const val TAG = "CrashLogger"
    private const val DIRECTORY = "crash_logs"
    private const val MAX_FILES = 5
    private const val MAX_STACK_LINES = 200

    fun install(context: Context) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            save(context.applicationContext, thread, throwable)
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun latestCrash(context: Context): String {
        val file = crashFiles(context).firstOrNull() ?: return ""
        return try {
            file.readText()
        } catch (e: IOException) {
            Log.e(TAG, "Failed to read crash log", e)
            ""
        }
    }

    fun clear(context: Context) {
        crashFiles(context).forEach { it.delete() }
    }

    private fun save(context: Context, thread: Thread, throwable: Throwable) {
        try {
            val directory = File(context.filesDir, DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) return

            val header = buildString {
                append("Time: ").append(formatTime())
                append("\nThread: ").append(thread.name)
                append("\nDevice: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                append("\nAndroid: ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(')')
                append("\nVersion: ").append(BuildConfig.VERSION_NAME)
                append("\n\n")
            }
            val stack = Log.getStackTraceString(throwable)
                .lineSequence()
                .take(MAX_STACK_LINES)
                .joinToString("\n")

            File(directory, "crash_${formatFileName()}.txt").writeText(header + stack + "\n")
            trimOldFiles(directory)
        } catch (e: IOException) {
            Log.e(TAG, "Failed to save crash log", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "No permission to save crash log", e)
        }
    }

    private fun formatTime(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun formatFileName(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun crashFiles(context: Context): List<File> {
        val directory = File(context.filesDir, DIRECTORY)
        return directory.listFiles()?.filter { it.isFile && it.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    private fun trimOldFiles(directory: File) {
        val files = directory.listFiles()?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { it.delete() }
    }
}
