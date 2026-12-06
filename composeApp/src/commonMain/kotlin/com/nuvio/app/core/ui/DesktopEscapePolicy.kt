package com.nuvio.app.core.ui

/**
 * What the desktop Escape key does (DR-43). Escape closes the topmost thing: an open overlay first, else one
 * screen of the stack; at a tab root there is nothing to close, so it does nothing. It used to return to Home from
 * any other tab, which made a stray Escape throw away where the person was. Pure, so it tests without Compose.
 */
internal object DesktopEscapePolicy {
    enum class Action { CLOSE_OVERLAY, POP, NOTHING }

    fun decide(overlayOpen: Boolean, stackDepth: Int): Action = when {
        overlayOpen -> Action.CLOSE_OVERLAY
        stackDepth > 1 -> Action.POP
        else -> Action.NOTHING
    }
}
