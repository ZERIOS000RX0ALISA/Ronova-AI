package com.example.diagnostics

import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight Watchdog for detecting main-thread stalls and potential ANRs.
 * Posts a heartbeat token to the main Looper every [checkIntervalMs].
 * If the main thread takes longer than [timeoutMs] to respond, logs an ANR_WARNING
 * with the main thread's current execution stack trace.
 */
class RonovaAnrWatchdog(
    private val timeoutMs: Long = 3500L,
    private val checkIntervalMs: Long = 2000L
) : Thread("Ronova-ANR-Watchdog") {

    init {
        // Must be configured before start() to prevent IllegalThreadStateException
        try {
            isDaemon = true
        } catch (_: Throwable) {}
    }

    private val isRunning = AtomicBoolean(true)
    private var lastWarningTimestamp = 0L
    private val minWarningIntervalMs = 10000L // Prevent log spamming during long stalls

    @Volatile
    private var tick = 0L

    @Volatile
    private var reportedTick = 0L

    private val tickerRunnable = Runnable {
        tick++
    }

    override fun run() {
        try {
            val mainLooper = Looper.getMainLooper() ?: return
            val mainHandler = Handler(mainLooper)

            while (isRunning.get()) {
                val startTick = tick
                try {
                    mainHandler.post(tickerRunnable)
                } catch (_: Throwable) {
                    break
                }

                try {
                    sleep(checkIntervalMs)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                    break
                }

                if (!isRunning.get()) break

                // If tick did not increment within checkIntervalMs, check if timeout exceeded
                if (tick == startTick) {
                    val now = System.currentTimeMillis()
                    if (now - lastWarningTimestamp >= minWarningIntervalMs && reportedTick != startTick) {
                        reportedTick = startTick
                        lastWarningTimestamp = now

                        try {
                            val mainThread = mainLooper.thread
                            val stackTrace = mainThread.stackTrace
                            val topFrames = stackTrace.take(5)
                            val appFrames = stackTrace.filter { it.className.startsWith("com.example") }.take(4)
                            val combinedFrames = (topFrames + appFrames).distinct().joinToString(" <- ") { frame ->
                                "${frame.className.substringAfterLast('.')}.${frame.methodName}:${frame.lineNumber}"
                            }

                            if (RonovaLogManager.isInitialized()) {
                                val manager = RonovaLogManager.getInstance()
                                manager.logSync(
                                    level = LogLevel.WARN,
                                    category = LogCategory.CRASH_ANR,
                                    eventName = "ANR_WARNING",
                                    message = "Main thread unresponsive for > ${checkIntervalMs}ms. Stack: $combinedFrames",
                                    component = "AnrWatchdog"
                                )
                                manager.updateStatus()
                            }
                        } catch (_: Throwable) {}
                    }
                }
            }
        } catch (_: Throwable) {
            // Watchdog thread must never crash the application
        }
    }

    fun stopWatchdog() {
        try {
            isRunning.set(false)
            interrupt()
        } catch (_: Throwable) {}
    }
}
