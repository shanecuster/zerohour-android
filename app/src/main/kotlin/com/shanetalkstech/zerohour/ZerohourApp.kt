package com.shanetalkstech.zerohour

import android.app.Application
import com.shanetalkstech.zerohour.log.ErrorLog
import com.shanetalkstech.zerohour.log.ExitRecords

/**
 * The app "process" itself. Android creates exactly one of these before any
 * screen opens (the manifest's `android:name=".ZerohourApp"` points here), so
 * it is the right place for setup that must happen before anything can fail.
 *
 * Its job: open the error log and install a safety net that writes a crash to
 * the log before the app dies.
 */
class ZerohourApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ErrorLog.init(this)

        // Look back at how the previous runs ended and log native crashes and
        // freezes, which the handler below cannot catch. A separate thread
        // keeps this file reading off the startup path.
        Thread { ExitRecords.recordNewExits(applicationContext) }.start()

        // Android calls this "default uncaught-exception handler" when any
        // thread dies from an exception nothing caught: a crash. We remember
        // the one that was already installed (Android's own, which shows the
        // "app keeps stopping" dialog and ends the process) so the crash
        // still behaves exactly as before, only with a log entry first.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                ErrorLog.record("crash (thread ${thread.name})", throwable)
            } catch (ignored: Throwable) {
                // Logging must never get in the way of the crash itself.
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
