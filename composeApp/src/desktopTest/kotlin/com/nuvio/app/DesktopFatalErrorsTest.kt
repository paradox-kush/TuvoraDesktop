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
        assertFalse(DesktopFatalErrorPolicy.isUnrecoverable(IllegalStateException("layout state is not idle")))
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
}
