package com.claybird.driveshelf

import android.content.Context
import java.io.File

/** Saves the last uncaught Java/Kotlin crash to a file so it can be shown on the Torrent screen. */
object CrashLog {
    private fun file(context: Context) = File(context.applicationContext.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file(context).writeText(
                    "${java.util.Date()} on ${thread.name}\n" + android.util.Log.getStackTraceString(error).take(3000)
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun last(context: Context): String? = file(context).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }

    fun clear(context: Context) {
        file(context).delete()
    }
}
