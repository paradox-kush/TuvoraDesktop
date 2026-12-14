package com.nuvio.app

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopFatalErrorsTest {
    @AfterTest
    fun reset() = DesktopFatalErrorExit.resetForTest()

    // TUVORA-DESKTOP-1: PostHog placed the skiko load failure on Windows 8.1 (os.version 6.3).
    @Test
    fun graphicsFailureOnWindowsOlderThanTenSaysWindowsTenIsNeeded() {
        for (version in listOf("6.3", "6.2", "6.1")) {
            val notice = DesktopFatalErrorPolicy.graphicsLibraryFailed("Windows 8.1", version)
            assertTrue(notice.body.contains("Windows 10 or later"), "os.version $version")
        }
    }

    @Test
    fun graphicsFailureOnCurrentOrUnknownWindowsPointsAtUpdatesAndDrivers() {
        for ((name, version) in listOf("Windows 11" to "10.0", "Windows 10" to "10.0", "Windows 10" to "", "Windows 10" to "x")) {
            val notice = DesktopFatalErrorPolicy.graphicsLibraryFailed(name, version)
            assertFalse(notice.body.contains("Windows 10 or later"), "$name $version")
            assertTrue(notice.body.contains("graphics driver"), "$name $version")
        }
    }

    @Test
    fun outOfMemoryAnywhereInTheCauseChainIsUnrecoverable() {
        assertTrue(DesktopFatalErrorPolicy.isUnrecoverable(OutOfMemoryError("Java heap space")))
        assertTrue(DesktopFatalErrorPolicy.isUnrecoverable(RuntimeException("wrapped", OutOfMemoryError())))
        assertEquals(DesktopFatalErrorPolicy.outOfMemory, DesktopFatalErrorPolicy.unrecoverableNotice(OutOfMemoryError()))
    }

    // TUVORA-DESKTOP-3: an exception escaping measure strands Compose's layoutState, and every later
    // event throws this. The window is dead whatever broke it first, not only after an OOM.
    @Test
    fun strandedComposeLayoutStateIsUnrecoverable() {
        val stranded = IllegalStateException("layout state is not idle before measure starts")
        assertEquals(DesktopFatalErrorPolicy.brokenWindow, DesktopFatalErrorPolicy.unrecoverableNotice(stranded))
        assertTrue(DesktopFatalErrorPolicy.isUnrecoverable(RuntimeException("wrapped", stranded)))
    }

    @Test
    fun otherIllegalStatesAndTheSameTextInAnotherTypeStayRecoverable() {
        assertFalse(DesktopFatalErrorPolicy.isUnrecoverable(IllegalStateException("boom")))
        assertFalse(DesktopFatalErrorPolicy.isUnrecoverable(IllegalStateException()))
        assertFalse(DesktopFatalErrorPolicy.isUnrecoverable(RuntimeException("layout state is not idle")))
    }

    // On an unattended PC nobody answers the dialog; JOptionPane blocks its thread, so a halt timer
    // armed after it never starts and the broken process stays up forever.
    @Test
    fun hardHaltIsArmedBeforeTheDialogThenTheProcessExits() {
        val calls = mutableListOf<String>()
        DesktopFatalErrorExit.closeSequence(
            error = OutOfMemoryError(),
            armHardHalt = { calls += "arm halt" },
            tellUser = { calls += "dialog: ${it.title}" },
            exit = { calls += "exit" },
        )
        assertEquals(listOf("arm halt", "dialog: Tuvora has to close", "exit"), calls)
        assertEquals(60_000L, DesktopFatalErrorExit.HARD_HALT_GRACE_MS)
    }

    @Test
    fun aDialogThatFailsDoesNotStopTheExit() {
        var exited = false
        DesktopFatalErrorExit.closeSequence(
            error = IllegalStateException("layout state is not idle before measure starts"),
            armHardHalt = {},
            tellUser = { throw OutOfMemoryError() },
            exit = { exited = true },
        )
        assertTrue(exited)
    }

    @Test
    fun strandedLayoutIsReportedFirstThenClosesTheApp() {
        val calls = mutableListOf<String>()
        val previous = Thread.UncaughtExceptionHandler { _, _ -> calls += "report" }

        DesktopFatalErrorExit.handle(
            previous,
            Thread.currentThread(),
            IllegalStateException("layout state is not idle before measure starts"),
        ) { calls += "close" }

        assertEquals(listOf("report", "close"), calls)
    }

    // TUVORA-DESKTOP-3: after the OOM the window stayed up and every click threw. The handler must
    // let the reporters record the OOM first, then end the process — once, however many threads hit it.
    @Test
    fun outOfMemoryIsReportedFirstThenClosesTheAppOnce() {
        val calls = mutableListOf<String>()
        val previous = Thread.UncaughtExceptionHandler { _, e -> calls += "report ${e::class.simpleName}" }
        val close: (Throwable) -> Unit = { calls += "close" }
        val thread = Thread.currentThread()

        DesktopFatalErrorExit.handle(previous, thread, OutOfMemoryError(), close)
        DesktopFatalErrorExit.handle(previous, thread, OutOfMemoryError(), close)

        assertEquals(
            listOf("report OutOfMemoryError", "close", "report OutOfMemoryError"),
            calls,
        )
    }

    @Test
    fun ordinaryUncaughtErrorsAreOnlyReported() {
        val calls = mutableListOf<String>()
        val previous = Thread.UncaughtExceptionHandler { _, _ -> calls += "report" }

        DesktopFatalErrorExit.handle(previous, Thread.currentThread(), IllegalStateException("boom")) { calls += "close" }

        assertEquals(listOf("report"), calls)
    }

    @Test
    fun aReporterThatThrowsDoesNotStopTheClose() {
        var closed = false
        val previous = Thread.UncaughtExceptionHandler { _, _ -> error("reporter failed") }

        DesktopFatalErrorExit.handle(previous, Thread.currentThread(), OutOfMemoryError()) { closed = true }

        assertTrue(closed)
    }

    // TUVORA-DESKTOP-1: the old preflight rethrew from main, so services already started (Discord,
    // recordings) kept a windowless process alive. It must report exactly as before, explain, flush,
    // then end the process.
    @Test
    fun graphicsLoadFailureIsReportedThenExplainedThenFlushedThenExits() {
        val calls = mutableListOf<String>()
        val failure = UnsatisfiedLinkError("skiko-windows-x64.dll: The specified procedure could not be found")

        preflightGraphicsLibrary(
            osName = "Windows 8.1",
            osVersion = "6.3",
            load = { throw failure },
            report = { calls += if (it === failure) "report" else "report other" },
            tellUser = { calls += if (it.body.contains("Windows 10 or later")) "dialog" else "dialog other" },
            flushReports = { calls += "flush" },
            exit = { calls += "exit" },
        )

        assertEquals(listOf("report", "dialog", "flush", "exit"), calls)
    }

    @Test
    fun graphicsLoadFailureStillExitsWhenReportingAndTheDialogFail() {
        var exited = false
        preflightGraphicsLibrary(
            osName = "Windows 10",
            osVersion = "10.0",
            load = { throw UnsatisfiedLinkError() },
            report = { error("reporter failed") },
            tellUser = { error("headless") },
            flushReports = { error("flush failed") },
            exit = { exited = true },
        )
        assertTrue(exited)
    }

    @Test
    fun graphicsPreflightDoesNothingWhenSkikoLoadsOrOffWindows() {
        val calls = mutableListOf<String>()
        val record: (Any) -> Unit = { calls += it.toString() }
        preflightGraphicsLibrary("Windows 11", "10.0", load = {}, report = record, tellUser = record,
            flushReports = { calls += "flush" }, exit = { calls += "exit" })
        preflightGraphicsLibrary("Mac OS X", "15.0", load = { calls += "loaded" }, report = record,
            tellUser = record, flushReports = { calls += "flush" }, exit = { calls += "exit" })
        assertEquals(emptyList<String>(), calls)
    }
}
