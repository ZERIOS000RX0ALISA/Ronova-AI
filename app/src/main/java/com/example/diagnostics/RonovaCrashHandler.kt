package com.example.diagnostics

/**
 * Uncaught exception handler that captures crash diagnostics to Ronova Log
 * before delegating to the standard system handler.
 */
class RonovaCrashHandler private constructor(
    private val defaultHandler: Thread.UncaughtExceptionHandler?
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            if (RonovaLogManager.isInitialized()) {
                val sanitizedDetails = RonovaLogSanitizer.sanitizeThrowable(throwable, maxFrames = 10)
                RonovaLogManager.getInstance().logSync(
                    level = LogLevel.ERROR,
                    category = LogCategory.CRASH_ANR,
                    eventName = "UNCAUGHT_EXCEPTION",
                    message = "Crash on thread '${thread.name}': $sanitizedDetails",
                    component = "CrashHandler"
                )
                // Force immediate synchronous flush of active log before process terminates
                RonovaLogManager.getInstance().flushSync()
            }
        } catch (_: Throwable) {
            // Never suppress crash delegation
        } finally {
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        @Volatile
        private var isInstalled = false

        @Synchronized
        fun install() {
            if (isInstalled) return
            val current = Thread.getDefaultUncaughtExceptionHandler()
            if (current is RonovaCrashHandler) {
                isInstalled = true
                return
            }
            Thread.setDefaultUncaughtExceptionHandler(RonovaCrashHandler(current))
            isInstalled = true
        }
    }
}
