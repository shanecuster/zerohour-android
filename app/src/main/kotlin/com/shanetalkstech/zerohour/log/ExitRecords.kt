package com.shanetalkstech.zerohour.log

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records deaths of the app that our own crash handler cannot see.
 *
 * The handler in [com.shanetalkstech.zerohour.ZerohourApp] catches Kotlin and
 * Java exceptions. Two kinds of death skip it entirely, because the process is
 * killed from outside before any of our code can run:
 *
 * - a **native crash**: the Rust library (or JNA) crashing at the machine level;
 * - an **ANR** ("application not responding"): the screen froze for too long.
 *
 * Android 11 (API 30) added a history of why each recent run of the app ended.
 * On the next launch we read that history and write the two kinds above to the
 * error log, once each. On older Android versions there is no such history,
 * so this does nothing there.
 */
object ExitRecords {

    /** Where we remember the newest exit already written (a private preferences file). */
    private const val PREFS = "exit_records"
    private const val KEY_LAST = "last_exit_time"

    /** Most of an ANR's trace to keep, so one entry cannot fill the log. */
    private const val MAX_TRACE_CHARS = 6_000

    /**
     * Reads the exit history and logs anything new. Safe to call on every
     * start; it never throws. It does file reading, so call it off the main
     * thread.
     */
    fun recordNewExits(context: Context) {
        // The exit history exists from Android 11 (API 30); the app supports 8.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return
            // (package = null means "this app", 0 and 0 mean "no filters"),
            // newest first.
            val exits = manager.getHistoricalProcessExitReasons(null, 0, 0)

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong(KEY_LAST, 0L)

            // Oldest first, so the log reads in the order things happened.
            for (info in exits.filter { it.timestamp > lastSeen }.asReversed()) {
                val kind = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                    ApplicationExitInfo.REASON_ANR -> "app not responding (ANR)"
                    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
                    // Ordinary endings (swiped away, low memory, our own Java
                    // crashes, which are already logged) are not recorded.
                    else -> continue
                }
                ErrorLog.recordMessage("previous run: $kind", describe(info))
            }

            // Remember the newest exit we looked at (even ones we skipped), so
            // the next launch starts after it.
            exits.maxOfOrNull { it.timestamp }?.let { newest ->
                if (newest > lastSeen) prefs.edit().putLong(KEY_LAST, newest).apply()
            }
        } catch (e: Exception) {
            // Reading the history is a bonus; failing must never crash a launch.
        }
    }

    /**
     * The details Android gives about one exit, as text for the log entry.
     *
     * `@RequiresApi` tells Android's code checker (lint) that this function
     * only runs on Android 11 (API 30) or newer. It is only called from
     * [recordNewExits], after the version check at the top of that function.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun describe(info: ApplicationExitInfo): String {
        val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(info.timestamp))
        val out = StringBuilder()
        out.append("happened: ").append(whenText).append('\n')
        out.append("description: ").append(info.description ?: "none").append('\n')
        out.append("status: ").append(info.status).append('\n')
        out.append("memory (pss, KB): ").append(info.pss)

        // An ANR's trace is plain text and shows what each thread was doing.
        // A native crash's trace is a binary format (a "tombstone"), so it is
        // not copied; the description above says which signal killed the app.
        if (info.reason == ApplicationExitInfo.REASON_ANR) {
            try {
                info.traceInputStream?.bufferedReader()?.use { reader ->
                    val text = reader.readText().take(MAX_TRACE_CHARS)
                    if (text.isNotBlank()) out.append("\n\n").append(text)
                }
            } catch (e: Exception) {
                // No trace available; the lines above still help.
            }
        }
        return out.toString()
    }
}
