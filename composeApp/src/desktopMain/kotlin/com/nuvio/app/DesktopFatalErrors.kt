package com.nuvio.app

import io.sentry.Sentry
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
     * to a PC on Windows 8.1 (`os.version` 6.3), below the official Compose Multiplatform desktop
     * minimum of Windows 10
     * (https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html).
     * Windows reports "the specified procedure could not be found": the DLL imports a system API
     * that older Windows lacks. Precedent only: JetBrains/skiko#540 was the same symptom from
     * `GetDpiForWindow` on Windows Server 2012, fixed in skiko PR #541 (2022); the import failing for
     * us is a different one. A software renderer does not help: it lives in the same DLL.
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

    val brokenWindow = Notice(
        title = "Tuvora has to close",
        body = "Tuvora hit an error its window can't recover from. Open it again to carry on.",
    )

    /**
     * What to tell the user before closing, or null when the process can go on.
     *
     * - An OutOfMemoryError that escaped to the default handler has already unwound through whatever
     *   it interrupted (TUVORA-DESKTOP-2).
     * - "layout state is not idle before measure starts": Compose's MeasurePassDelegate leaves a
     *   node's layoutState stranded when ANY exception escapes measure, so every later input event or
     *   frame on that window throws the same thing (TUVORA-DESKTOP-3: six of them in the five seconds
     *   after the OOM, same session). The window looks alive but is not, whatever broke it first.
     */
    fun unrecoverableNotice(error: Throwable): Notice? {
        for (cause in generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH)) {
            if (cause is OutOfMemoryError) return outOfMemory
            if (cause is IllegalStateException &&
                cause.message?.contains(STRANDED_LAYOUT_MESSAGE, ignoreCase = true) == true
            ) {
                return brokenWindow
            }
        }
        return null
    }

    fun isUnrecoverable(error: Throwable): Boolean = unrecoverableNotice(error) != null

    private const val STRANDED_LAYOUT_MESSAGE = "layout state is not idle"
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

    /**
     * The close sequence, in order. The halt timer is armed BEFORE the dialog: JOptionPane blocks
     * its thread until someone clicks OK, and on an unattended PC nobody does, so a timer armed after
     * it would never start and the broken process would stay up forever.
     */
    internal fun closeSequence(
        error: Throwable,
        armHardHalt: () -> Unit,
        tellUser: (DesktopFatalErrorPolicy.Notice) -> Unit,
        exit: () -> Unit,
    ) {
        armHardHalt()
        val notice = DesktopFatalErrorPolicy.unrecoverableNotice(error) ?: DesktopFatalErrorPolicy.brokenWindow
        // The dialog itself may fail under memory pressure; closing must not depend on it.
        runCatching { tellUser(notice) }
        exit()
    }

    private fun closeAfterTellingTheUser(error: Throwable) {
        // Own thread: the failing thread may be the EDT, and System.exit waits for shutdown hooks that
        // may need it.
        Thread({
            closeSequence(
                error = error,
                armHardHalt = {
                    // Covers both an unanswered dialog and a shutdown hook that hangs on a starved heap.
                    Thread({
                        runCatching { Thread.sleep(HARD_HALT_GRACE_MS) }
                        Runtime.getRuntime().halt(EXIT_CODE)
                    }, "FatalErrorHalt").apply { isDaemon = true }.start()
                },
                tellUser = { notice ->
                    JOptionPane.showMessageDialog(null, notice.body, notice.title, JOptionPane.ERROR_MESSAGE)
                },
                exit = { exitProcess(EXIT_CODE) },
            )
        }, "FatalErrorExit").start()
    }

    internal const val EXIT_CODE = 3
    internal const val HARD_HALT_GRACE_MS = 60_000L
}

/**
 * Loads Skiko up front on Windows so a failure is explained instead of the app vanishing. Runs right
 * after Sentry starts and before any service (Discord, recordings, feature services): a process that
 * can never show a window must not start them.
 *
 * On failure: report it through the uncaught-exception chain exactly as the old rethrow from main did
 * (PostHog's crash record, then Sentry), tell the user, let Sentry flush, then exit.
 */
internal fun preflightGraphicsLibrary() {
    preflightGraphicsLibrary(
        osName = System.getProperty("os.name", ""),
        osVersion = System.getProperty("os.version", ""),
        load = { org.jetbrains.skiko.Library.load() },
        report = { error ->
            Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(Thread.currentThread(), error)
                ?: error.printStackTrace()
        },
        tellUser = { notice ->
            JOptionPane.showMessageDialog(null, notice.body, notice.title, JOptionPane.ERROR_MESSAGE)
        },
        flushReports = { if (Sentry.isEnabled()) Sentry.flush(PREFLIGHT_FLUSH_TIMEOUT_MS) },
        exit = { exitProcess(PREFLIGHT_EXIT_CODE) },
    )
}

internal fun preflightGraphicsLibrary(
    osName: String,
    osVersion: String,
    load: () -> Unit,
    report: (Throwable) -> Unit,
    tellUser: (DesktopFatalErrorPolicy.Notice) -> Unit,
    flushReports: () -> Unit,
    exit: () -> Unit,
) {
    if (!osName.startsWith("Windows", ignoreCase = true)) return
    val error = try {
        load()
        return
    } catch (error: Throwable) {
        error
    }
    // Each step is guarded: none may stop the ones after it, and the process must end.
    runCatching { report(error) }
    runCatching { tellUser(DesktopFatalErrorPolicy.graphicsLibraryFailed(osName, osVersion)) }
    runCatching { flushReports() }
    exit()
}

private const val PREFLIGHT_FLUSH_TIMEOUT_MS = 3_000L
private const val PREFLIGHT_EXIT_CODE = 2
