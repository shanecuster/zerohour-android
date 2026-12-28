package com.shanetalkstech.zerohour.log

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app-wide error log: the one place the rest of the app calls to say
 * "something went wrong, remember it".
 *
 * [ErrorLogStore] does the file work (and is unit-tested without Android);
 * this object adds the Android-specific parts: where the file lives, the
 * timestamp, and which version of the app wrote each entry.
 *
 * Everything stays on the device. Nothing here touches the network; the only
 * way the text leaves the phone is when the person taps copy or share on the
 * Logs screen.
 *
 * Calling [record] is always safe: if the log has not been set up yet, or the
 * disk is full, it quietly does nothing rather than adding a second error.
 */
object ErrorLog {

    /** The file store; `null` until [init] runs (see [com.shanetalkstech.zerohour.ZerohourApp]). */
    @Volatile
    private var store: ErrorLogStore? = null

    /** "0.4.2 (11)": stamped on every entry so a report says which build it came from. */
    @Volatile
    private var versionLabel: String = "unknown"

    /**
     * Opens the log. Called once, as the app process starts. The file is
     * `errors.log` in the app's private storage (`filesDir`), which other apps
     * cannot read and which Android deletes when the app is uninstalled.
     */
    fun init(context: Context) {
        store = ErrorLogStore(File(context.filesDir, "errors.log"))
        versionLabel = try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            // `longVersionCode` needs Android 9 (API 28); the app supports
            // Android 8 (API 26), which only has the older `versionCode`.
            val code = if (Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            "${info.versionName ?: "?"} ($code)"
        } catch (e: Exception) {
            "unknown"
        }
    }

    /**
     * Records a caught exception. [source] says where it happened, in a few
     * plain words ("refresh", "add feed", "crash"). The entry holds the
     * exception's type, message and full stack trace (including "caused by").
     */
    fun record(source: String, t: Throwable) {
        append(source, stackTraceOf(t))
    }

    /**
     * Records a failure that has no exception, only a message (for example a
     * feed the Rust core reported it could not fetch).
     */
    fun recordMessage(source: String, message: String) {
        append(source, message)
    }

    /** Every entry, newest first (the order the Logs screen shows). */
    fun entries(): List<String> = store?.entries()?.asReversed() ?: emptyList()

    /** How big the log file is now, in bytes (shown on the About tab). */
    fun sizeBytes(): Long = store?.sizeBytes() ?: 0L

    /** Deletes every entry. Returns false if the file could not be removed. */
    fun clear(): Boolean = store?.clear() ?: true

    // --- Private helpers -------------------------------------------------------

    /** Adds one entry with a "time | version | source" header line. */
    private fun append(source: String, body: String) {
        val s = store ?: return
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        s.append("$time | $versionLabel | $source", body)
    }

    /** Turns an exception into the multi-line text Java prints for crashes. */
    private fun stackTraceOf(t: Throwable): String {
        val out = StringWriter()
        PrintWriter(out).use { t.printStackTrace(it) }
        return out.toString()
    }
}
