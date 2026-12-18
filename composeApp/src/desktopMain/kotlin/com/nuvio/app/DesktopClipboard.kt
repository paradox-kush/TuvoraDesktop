package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.text.AnnotatedString
import com.nuvio.app.core.ui.NuvioToastController
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryLevel
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.FlavorListener
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.IOException
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.desktop_clipboard_copy_busy
import nuvio.composeapp.generated.resources.desktop_clipboard_paste_busy
import org.jetbrains.compose.resources.stringResource
import java.awt.datatransfer.Clipboard as AwtClipboard

/**
 * What to do when the system clipboard is held open by another process (TUVORA-DESKTOP-8). Pure.
 *
 * On Windows only one process can have the clipboard open; while another one does (a clipboard
 * manager, a remote-desktop client, an app mid-copy), every AWT clipboard call throws
 * IllegalStateException("cannot open system clipboard") — the documented "clipboard is currently
 * unavailable" of [java.awt.datatransfer.Clipboard.getContents] / setContents. The Windows convention
 * is to retry a few times after a short pause (OpenClipboard docs; WinForms retries SetDataObject).
 * These calls run on the event thread, so the pauses stay a few tens of milliseconds in total.
 */
internal object ClipboardBusyPolicy {
    const val BUSY_MESSAGE = "cannot open system clipboard"

    /** A copy or paste the user asked for: worth a slightly longer wait (3 pauses, 45 ms at most). */
    const val EXPLICIT_ATTEMPTS = 4

    /** Compose checking whether Paste should be offered: one retry, then "nothing to paste". */
    const val PASSIVE_ATTEMPTS = 2
    const val PAUSE_MS = 15L
    private const val MAX_CAUSE_DEPTH = 8

    sealed interface Outcome<out T> {
        data class Done<T>(val value: T) : Outcome<T>
        data object Busy : Outcome<Nothing>
    }

    /**
     * Runs one AWT clipboard call, retrying while it reports the clipboard unavailable. Only
     * IllegalStateException means "busy" for these calls; anything else propagates untouched.
     */
    fun <T> attempt(
        attempts: Int,
        pauseMs: Long = PAUSE_MS,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
        block: () -> T,
    ): Outcome<T> {
        require(attempts >= 1)
        for (index in 0 until attempts) {
            try {
                return Outcome.Done(block())
            } catch (_: IllegalStateException) {
                if (index < attempts - 1) sleep(pauseMs)
            }
        }
        return Outcome.Busy
    }

    /**
     * Whether an error that reached the uncaught handler is exactly the busy clipboard, from a
     * clipboard call we could not wrap (Compose internals in a popup layer). Narrow on purpose:
     * the exact type and message, nothing else.
     */
    fun isUncaughtBusyClipboard(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).any { cause ->
            cause is IllegalStateException &&
                cause.message?.contains(BUSY_MESSAGE, ignoreCase = true) == true
        }
}

/**
 * The system clipboard with busy retries. Every read that Compose makes on its own (is there text
 * to paste?) answers "nothing" when the clipboard stays busy; a write the user asked for that still
 * fails is handed to [onWriteBusy] with a way to write again.
 */
internal class FailSoftAwtClipboard(
    private val delegate: AwtClipboard,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val onWriteBusy: (retry: () -> Unit) -> Unit = {},
) : AwtClipboard(delegate.name) {

    fun readContents(attempts: Int): ClipboardBusyPolicy.Outcome<Transferable?> =
        ClipboardBusyPolicy.attempt(attempts, sleep = sleep) { delegate.getContents(null) }

    /** True when written; false when the clipboard stayed busy (already reported). */
    fun writeContents(contents: Transferable, owner: ClipboardOwner?): Boolean {
        val written = ClipboardBusyPolicy.attempt(ClipboardBusyPolicy.EXPLICIT_ATTEMPTS, sleep = sleep) {
            delegate.setContents(contents, owner)
        } is ClipboardBusyPolicy.Outcome.Done
        if (!written) onWriteBusy { writeContents(contents, owner) }
        return written
    }

    private fun <T> passive(fallback: T, block: () -> T): T =
        when (val outcome = ClipboardBusyPolicy.attempt(ClipboardBusyPolicy.PASSIVE_ATTEMPTS, sleep = sleep, block = block)) {
            is ClipboardBusyPolicy.Outcome.Done -> outcome.value
            ClipboardBusyPolicy.Outcome.Busy -> fallback
        }

    override fun getContents(requestor: Any?): Transferable? = passive(null) { delegate.getContents(requestor) }

    override fun setContents(contents: Transferable, owner: ClipboardOwner?) {
        writeContents(contents, owner)
    }

    override fun getAvailableDataFlavors(): Array<DataFlavor> =
        passive(emptyArray()) { delegate.availableDataFlavors }

    override fun isDataFlavorAvailable(flavor: DataFlavor): Boolean =
        passive(false) { delegate.isDataFlavorAvailable(flavor) }

    override fun getData(flavor: DataFlavor): Any =
        when (val outcome = ClipboardBusyPolicy.attempt(ClipboardBusyPolicy.PASSIVE_ATTEMPTS, sleep = sleep) { delegate.getData(flavor) }) {
            is ClipboardBusyPolicy.Outcome.Done -> outcome.value
            // Declared by getData, and what callers already treat as "no such data".
            ClipboardBusyPolicy.Outcome.Busy -> throw UnsupportedFlavorException(flavor)
        }

    override fun addFlavorListener(listener: FlavorListener?) = delegate.addFlavorListener(listener)
    override fun removeFlavorListener(listener: FlavorListener?) = delegate.removeFlavorListener(listener)
    override fun getFlavorListeners(): Array<FlavorListener> = delegate.flavorListeners
}

/** Clears the clipboard, as Compose's own clipboard does for a null entry. */
private object EmptyClipboardContents : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = emptyArray()
    override fun isDataFlavorSupported(flavor: DataFlavor?): Boolean = false
    override fun getTransferData(flavor: DataFlavor?): Any = throw UnsupportedFlavorException(flavor)
}

/**
 * [LocalClipboard] for the window: what Compose text fields use for Copy, Cut and Paste, and to
 * decide whether Paste is offered. A busy clipboard reads as empty; a copy that stays busy is
 * reported through the shared [FailSoftAwtClipboard].
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class FailSoftComposeClipboard(private val awt: FailSoftAwtClipboard) : Clipboard {
    override suspend fun getClipEntry(): ClipEntry? {
        val contents = awt.getContents(null) ?: return null
        return if (contents.transferDataFlavors.isEmpty()) null else ClipEntry(contents)
    }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val contents = clipEntry?.asAwtTransferable ?: EmptyClipboardContents
        awt.writeContents(contents, contents as? ClipboardOwner)
    }

    override val nativeClipboard: NativeClipboard get() = awt
}

/**
 * [LocalClipboardManager] for the window. The app only calls it from buttons the user pressed (Copy
 * code, Copy link, Paste), so a read that stays busy is reported through [onReadBusy] and reads as
 * nothing. [hasText] is a passive check and stays silent.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalComposeUiApi::class)
internal class FailSoftClipboardManager(
    private val awt: FailSoftAwtClipboard,
    private val onReadBusy: () -> Unit,
) : ClipboardManager {
    override fun setText(annotatedString: AnnotatedString) {
        awt.writeContents(StringSelection(annotatedString.text), null)
    }

    override fun getText(): AnnotatedString? {
        val contents = explicitRead() ?: return null
        val text = try {
            contents.getTransferData(DataFlavor.stringFlavor) as? String
        } catch (_: UnsupportedFlavorException) {
            null
        } catch (_: IOException) {
            null
        }
        return text?.let(::AnnotatedString)
    }

    override fun hasText(): Boolean = awt.isDataFlavorAvailable(DataFlavor.stringFlavor)

    override fun getClip(): ClipEntry? = explicitRead()?.let(::ClipEntry)

    override fun setClip(clipEntry: ClipEntry?) {
        val contents = clipEntry?.asAwtTransferable ?: EmptyClipboardContents
        awt.writeContents(contents, contents as? ClipboardOwner)
    }

    override val nativeClipboard: NativeClipboard get() = awt

    private fun explicitRead(): Transferable? =
        when (val outcome = awt.readContents(ClipboardBusyPolicy.EXPLICIT_ATTEMPTS)) {
            is ClipboardBusyPolicy.Outcome.Done -> outcome.value
            ClipboardBusyPolicy.Outcome.Busy -> {
                onReadBusy()
                null
            }
        }
}

/**
 * Last line for clipboard calls the window-level wrappers cannot reach: Compose popup and dialog
 * layers provide their own stock clipboard, whose busy IllegalStateException is thrown inside a
 * Compose coroutine and goes, via kotlinx.coroutines' final resort, straight to the event thread's
 * uncaught-exception handler (it never unwinds through EventQueue.dispatchEvent, which is why
 * WindowsTouchEventQueue.dispatchEvent was merely the only app frame on that stack). It drops
 * exactly the busy clipboard, leaves a breadcrumb, and hands everything else on unchanged.
 */
internal class ClipboardBusyUncaughtGuard(
    private val next: Thread.UncaughtExceptionHandler,
    private val record: (Throwable) -> Unit,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, error: Throwable) {
        if (ClipboardBusyPolicy.isUncaughtBusyClipboard(error)) {
            runCatching { record(error) }
            return
        }
        next.uncaughtException(thread, error)
    }

    companion object {
        /**
         * Installs the guard as the event thread's own handler. The previous one is normally the
         * thread group, which forwards to the default handler as it is when the error happens, so
         * the crash reporters' later re-wrapping (Sentry consent, PostHog) still sees everything else.
         */
        fun installOnEventThread() {
            EventQueue.invokeLater {
                val thread = Thread.currentThread()
                val previous = thread.uncaughtExceptionHandler
                if (previous is ClipboardBusyUncaughtGuard) return@invokeLater
                thread.uncaughtExceptionHandler = ClipboardBusyUncaughtGuard(previous) { recordBusyClipboard() }
            }
        }

        private fun recordBusyClipboard() {
            if (!Sentry.isEnabled()) return
            Sentry.addBreadcrumb(
                Breadcrumb.info("system clipboard busy; call skipped (handled)").apply {
                    category = "clipboard"
                    level = SentryLevel.WARNING
                },
            )
        }
    }
}

/**
 * Gives the window's content a clipboard that never crashes on a busy Windows clipboard. A copy or
 * paste the user asked for that still fails says so; a copy failure offers Retry. The notice is posted
 * after the current input event so a caller's own "Copied" toast cannot replace it.
 */
@Suppress("DEPRECATION")
@Composable
internal fun ProvideFailSoftClipboard(content: @Composable () -> Unit) {
    val copyBusy by rememberUpdatedState(stringResource(Res.string.desktop_clipboard_copy_busy))
    val pasteBusy by rememberUpdatedState(stringResource(Res.string.desktop_clipboard_paste_busy))
    val retry by rememberUpdatedState(stringResource(Res.string.action_retry))
    val awt = remember {
        FailSoftAwtClipboard(
            delegate = Toolkit.getDefaultToolkit().systemClipboard,
            onWriteBusy = { writeAgain ->
                EventQueue.invokeLater {
                    NuvioToastController.show(
                        message = copyBusy,
                        durationMillis = CLIPBOARD_NOTICE_MS,
                        actionLabel = retry,
                        onAction = writeAgain,
                    )
                }
            },
        )
    }
    val clipboard = remember(awt) { FailSoftComposeClipboard(awt) }
    val manager = remember(awt) {
        FailSoftClipboardManager(awt) {
            EventQueue.invokeLater { NuvioToastController.show(pasteBusy, durationMillis = CLIPBOARD_NOTICE_MS) }
        }
    }
    CompositionLocalProvider(
        LocalClipboard provides clipboard,
        LocalClipboardManager provides manager,
        content = content,
    )
}

private const val CLIPBOARD_NOTICE_MS = 6_000L
