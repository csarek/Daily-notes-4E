package com.example.notewidget

import android.app.Application
import android.util.Log
import java.io.File

/** Összeomláskor elmenti a hibaszöveget, hogy a következő indításkor meg lehessen mutatni. */
class NoteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                File(filesDir, "last_crash.txt").writeText(
                    "Thread: ${thread.name}\n" + Log.getStackTraceString(throwable)
                )
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
