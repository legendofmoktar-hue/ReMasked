// Copyright 2023-2026 Citra Emulator Project / Azahar Emulator Project
// Licensed under GPLv2 or any later version
// Refer to the license.txt file included.

package org.citra.citra_emu.utils

import android.util.Log
import org.citra.citra_emu.CitraApplication
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CitraCrashHandler(
    private val defaultHandler: Thread.UncaughtExceptionHandler? =
        Thread.getDefaultUncaughtExceptionHandler()
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        writeException("Uncaught exception", thread, throwable)
        defaultHandler?.takeIf { it !== this }?.uncaughtException(thread, throwable)
    }

    companion object {
        private const val TAG = "CitraCrashHandler"

        @JvmStatic
        fun writeException(
            description: String,
            throwable: Throwable,
            thread: Thread = Thread.currentThread()
        ) {
            try {
                val context = CitraApplication.appContext
                val crashLog = File(context.filesDir, "citra_crash_log.txt")
                val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
                    .format(Date())
                crashLog.appendText(
                    buildString {
                        appendLine("--- $timestamp ---")
                        appendLine("Event: $description")
                        appendLine("Thread: ${thread.name} (id=${thread.id})")
                        appendLine(throwable.stackTraceToString())
                        appendLine()
                    },
                    Charsets.UTF_8
                )
            } catch (writeFailure: Throwable) {
                Log.e(TAG, "Failed to write crash log: $description", writeFailure)
                Log.e(TAG, "Original failure", throwable)
            }
        }
    }
}
