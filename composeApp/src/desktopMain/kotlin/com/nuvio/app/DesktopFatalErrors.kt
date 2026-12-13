package com.nuvio.app

import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JOptionPane
import kotlin.system.exitProcess

/**
 * What the user is told when the app cannot start or cannot go on. Pure: no AWT, no I/O.
 *
 * These strings are shown before (or after) Compose can run, so they cannot come from Compose
 * resources; they stay English until a pre-Compose string path exists.
 */
internal object DesktopFatalErrorPolicy {
    data class Notice(val title: String, val body: String)

    /**
     * Skiko's native library failed to load (TUVORA-DESKTOP-1). PostHog matched the 1.23.1 reports
     * to a PC on Windows 8.1 (`os.version` 6.3): skiko's DLL binds to Windows 10-era system APIs and
     * Windows reports "the specified procedure could not be found" — the same failure JetBrains/skiko#540
     * traced to `GetDpiForWindow` (Windows 10 1607+) on Windows Server 2012. A software renderer does
     * not help here: it lives in the same DLL that failed to load.
     */
    fun graphicsLibraryFailed(osName: String, osVersion: String): Notice {
        val windows = osName.startsWith("Windows", ignoreCase = true)
        val major = osVersion.substringBefore('.').trim().toIntOrNull()
        return if (windows && major != null && major < 10) {
            Notice(
                title = "Tuvora can't start",
                body = "Tuvora needs Windows 10 or later. This PC is running an older version of " +
                    "Windows that its graphics engine doesn't support.",
            )
        } else {
            Notice(
                title = "Tuvora can't start",
                body = "Tuvora couldn't load its graphics engine. Install the latest Windows updates " +
                    "and graphics driver, then open Tuvora again. If it still fails, reinstall Tuvora.",
            )
        }
    }

    val outOfMemory = Notice(
        title = "Tuvora has to close",
        body = "Tuvora ran out of memory and can't keep running safely. Open it again to carry on.",
    )

    /**
     * An error the process cannot continue after. An OutOfMemoryError that escaped to the default
     * handler has already unwound through whatever it interrupted; when that was Compose's
     * measure/layout pass the layout tree is left mid-measure, and every later input event fails with
     * "layout state is not idle before measure starts" (TUVORA-DESKTOP-3: six of them in the five
     * seconds after TUVORA-DESKTOP-2's OOM, same session). The window looks alive but is not.
     */
    fun isUnrecoverable(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is OutOfMemoryError }

    private const val MAX_CAUSE_DEPTH = 16
}

/**
 * Ends the process after an unrecoverable uncaught error, AFTER the crash reporters below it
 * (Sentry, PostHog, the telemetry crash record) have run. Install it last so it is the outermost
 * handler; a reporter installed later still hands on to it.
 */
internal object DesktopFatalErrorExit {
    private val exiting = AtomicBoolean(false)

    fun install(onUnrecoverable: (Throwable) -> Unit = ::closeAfterTellingTheUser) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            handle(previous, thread, error, onUnrecoverable)
        }
    }

    internal fun handle(
        previous: Thread.UncaughtExceptionHandler?,
        thread: Thread,
        error: Throwable,
        onUnrecoverable: (Throwable) -> Unit,
    ) {
        // Never ThreadGroup.uncaughtException here: it calls the default handler, i.e. us, again.
        try {
            if (previous != null) previous.uncaughtException(thread, error) else error.printStackTrace()
        } catch (_: Throwable) {
        }
        if (DesktopFatalErrorPolicy.isUnrecoverable(error) && exiting.compareAndSet(false, true)) {
            onUnrecoverable(error)
        }
    }

    /** Test hook: let the next unrecoverable error through again. */
    internal fun resetForTest() = exiting.set(false)

    private fun closeAfterTellingTheUser(@Suppress("UNUSED_PARAMETER") error: Throwable) {
        // Own thread: the failing thread may be the EDT, and System.exit waits for shutdown hooks that
        // may need it. The dialog itself may fail under memory pressure; closing must not depend on it.
        Thread({
            runCatching {
                val notice = DesktopFatalErrorPolicy.outOfMemory
                JOptionPane.showMessageDialog(null, notice.body, notice.title, JOptionPane.ERROR_MESSAGE)
            }
            // A shutdown hook that hangs on a starved heap must not keep a dead window on screen.
            Thread({
                runCatching { Thread.sleep(SHUTDOWN_GRACE_MS) }
                Runtime.getRuntime().halt(EXIT_CODE)
            }, "FatalErrorHalt").apply { isDaemon = true }.start()
            exitProcess(EXIT_CODE)
        }, "FatalErrorExit").start()
    }

    private const val EXIT_CODE = 3
    private const val SHUTDOWN_GRACE_MS = 10_000L
}

/**
 * Loads Skiko up front on Windows so a failure is explained instead of the app vanishing.
 * The failure is rethrown afterwards, so Sentry/PostHog still record it exactly as before.
 */
internal fun preflightGraphicsLibrary() {
    if (!System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) return
    try {
        org.jetbrains.skiko.Library.load()
    } catch (error: Throwable) {
        runCatching {
            val notice = DesktopFatalErrorPolicy.graphicsLibraryFailed(
                osName = System.getProperty("os.name", ""),
                osVersion = System.getProperty("os.version", ""),
            )
            JOptionPane.showMessageDialog(null, notice.body, notice.title, JOptionPane.ERROR_MESSAGE)
        }
        throw error
    }
}
