package com.nuvio.app

import androidx.compose.ui.text.AnnotatedString
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * TUVORA-DESKTOP-8: on Windows, AWT's clipboard throws IllegalStateException("cannot open system
 * clipboard") while another process holds the clipboard open. That escaped from a clipboard read on
 * the event thread and reached Sentry as an unhandled crash.
 */
class DesktopClipboardTest {

    /** Busy for the first [busyCalls] calls of every operation, then behaves like a normal clipboard. */
    private class FakeWindowsClipboard(var busyCalls: Int = Int.MAX_VALUE) : Clipboard("fake") {
        var calls = 0
        var stored: Transferable? = StringSelection("held")

        private fun openOrThrow() {
            calls++
            if (calls <= busyCalls) throw IllegalStateException(ClipboardBusyPolicy.BUSY_MESSAGE)
        }

        override fun getContents(requestor: Any?): Transferable? { openOrThrow(); return stored }
        override fun setContents(contents: Transferable?, owner: ClipboardOwner?) { openOrThrow(); stored = contents }
        override fun getAvailableDataFlavors(): Array<DataFlavor> { openOrThrow(); return stored?.transferDataFlavors ?: emptyArray() }
        override fun isDataFlavorAvailable(flavor: DataFlavor?): Boolean { openOrThrow(); return stored?.isDataFlavorSupported(flavor) == true }
        override fun getData(flavor: DataFlavor?): Any { openOrThrow(); return stored!!.getTransferData(flavor) }
    }

    private val noSleep: (Long) -> Unit = {}

    @Test
    fun `only the busy-clipboard IllegalStateException is classified as busy`() {
        assertTrue(ClipboardBusyPolicy.isUncaughtBusyClipboard(IllegalStateException("cannot open system clipboard")))
        assertTrue(ClipboardBusyPolicy.isUncaughtBusyClipboard(RuntimeException("wrapper", IllegalStateException("cannot open system clipboard"))))
        assertFalse(ClipboardBusyPolicy.isUncaughtBusyClipboard(IllegalStateException("layout state is not idle before measure starts")))
        assertFalse(ClipboardBusyPolicy.isUncaughtBusyClipboard(RuntimeException("cannot open system clipboard")))
        assertFalse(ClipboardBusyPolicy.isUncaughtBusyClipboard(OutOfMemoryError()))
    }

    @Test
    fun `a briefly busy clipboard is retried and then succeeds`() {
        val pauses = mutableListOf<Long>()
        var calls = 0
        val outcome = ClipboardBusyPolicy.attempt(attempts = 4, sleep = { pauses += it }) {
            calls++
            if (calls < 3) throw IllegalStateException("cannot open system clipboard")
            "text"
        }
        assertEquals(ClipboardBusyPolicy.Outcome.Done("text"), outcome)
        assertEquals(3, calls)
        assertEquals(listOf(ClipboardBusyPolicy.PAUSE_MS, ClipboardBusyPolicy.PAUSE_MS), pauses)
    }

    @Test
    fun `a clipboard that stays busy gives up after the attempts without sleeping after the last one`() {
        val pauses = mutableListOf<Long>()
        var calls = 0
        val outcome = ClipboardBusyPolicy.attempt(attempts = 4, sleep = { pauses += it }) {
            calls++
            throw IllegalStateException("cannot open system clipboard")
        }
        assertSame(ClipboardBusyPolicy.Outcome.Busy, outcome)
        assertEquals(4, calls)
        assertEquals(3, pauses.size)
    }

    @Test
    fun `errors other than a busy clipboard are not retried or hidden`() {
        var calls = 0
        assertFailsWith<UnsupportedOperationException> {
            ClipboardBusyPolicy.attempt(attempts = 4, sleep = noSleep) {
                calls++
                throw UnsupportedOperationException("other")
            }
        }
        assertEquals(1, calls)
    }

    @Test
    fun `passive reads of a busy clipboard return nothing instead of throwing`() {
        val clipboard = FailSoftAwtClipboard(FakeWindowsClipboard(), sleep = noSleep)
        assertNull(clipboard.getContents(null))
        assertEquals(0, clipboard.availableDataFlavors.size)
        assertFalse(clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor))
        assertFailsWith<java.awt.datatransfer.UnsupportedFlavorException> { clipboard.getData(DataFlavor.stringFlavor) }
    }

    @Test
    fun `compose text-field paste of a busy clipboard returns no entry instead of crashing`() = runBlocking {
        val clipboard = FailSoftComposeClipboard(FailSoftAwtClipboard(FakeWindowsClipboard(), sleep = noSleep))
        assertNull(clipboard.getClipEntry())
        assertIs<FailSoftAwtClipboard>(clipboard.nativeClipboard)
        Unit
    }

    @Test
    fun `an explicit copy to a busy clipboard reports it and its Retry writes again`() {
        val fake = FakeWindowsClipboard()
        var retry: (() -> Unit)? = null
        val manager = FailSoftClipboardManager(
            FailSoftAwtClipboard(fake, sleep = noSleep, onWriteBusy = { retry = it }),
            onReadBusy = { error("not a read") },
        )
        manager.setText(AnnotatedString("support code"))
        assertEquals(ClipboardBusyPolicy.EXPLICIT_ATTEMPTS, fake.calls)
        val retryWrite = retry ?: error("busy copy was not reported")

        fake.busyCalls = 0
        retryWrite()
        assertEquals("support code", fake.stored?.getTransferData(DataFlavor.stringFlavor))
    }

    @Test
    fun `an explicit paste from a busy clipboard reports it and returns nothing`() {
        var readBusy = 0
        val manager = FailSoftClipboardManager(
            FailSoftAwtClipboard(FakeWindowsClipboard(), sleep = noSleep),
            onReadBusy = { readBusy++ },
        )
        assertNull(manager.getText())
        assertEquals(1, readBusy)
    }

    @Test
    fun `copy and paste work normally once the clipboard is free`() {
        val fake = FakeWindowsClipboard(busyCalls = 1)
        val manager = FailSoftClipboardManager(
            FailSoftAwtClipboard(fake, sleep = noSleep, onWriteBusy = { error("not busy") }),
            onReadBusy = { error("not busy") },
        )
        assertEquals("held", manager.getText()?.text)
        manager.setText(AnnotatedString("invite"))
        assertEquals("invite", manager.getText()?.text)
    }

    @Test
    fun `the event-thread guard swallows only the busy clipboard and records it`() {
        val forwarded = mutableListOf<Throwable>()
        val recorded = mutableListOf<Throwable>()
        val guard = ClipboardBusyUncaughtGuard(
            next = { _, error -> forwarded += error },
            record = { recorded += it },
        )
        val busy = IllegalStateException("cannot open system clipboard")
        val other = IllegalStateException("something else")

        guard.uncaughtException(Thread.currentThread(), busy)
        guard.uncaughtException(Thread.currentThread(), other)

        assertEquals(listOf<Throwable>(busy), recorded)
        assertEquals(listOf<Throwable>(other), forwarded)
    }
}
