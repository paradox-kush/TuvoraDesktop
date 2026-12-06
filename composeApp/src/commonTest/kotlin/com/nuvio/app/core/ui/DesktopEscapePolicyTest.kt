package com.nuvio.app.core.ui

import com.nuvio.app.core.ui.DesktopEscapePolicy.Action
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopEscapePolicyTest {
    @Test
    fun `escape at a tab root does nothing and does not go Home`() {
        assertEquals(Action.NOTHING, DesktopEscapePolicy.decide(overlayOpen = false, stackDepth = 1), "root")
        assertEquals(Action.NOTHING, DesktopEscapePolicy.decide(overlayOpen = false, stackDepth = 0), "empty stack")
    }

    @Test
    fun `escape pops one screen when the stack is deeper than the root`() {
        assertEquals(Action.POP, DesktopEscapePolicy.decide(overlayOpen = false, stackDepth = 2))
        assertEquals(Action.POP, DesktopEscapePolicy.decide(overlayOpen = false, stackDepth = 5))
    }

    @Test
    fun `escape closes an open overlay before popping`() {
        assertEquals(Action.CLOSE_OVERLAY, DesktopEscapePolicy.decide(overlayOpen = true, stackDepth = 3), "over a stack")
        assertEquals(Action.CLOSE_OVERLAY, DesktopEscapePolicy.decide(overlayOpen = true, stackDepth = 1), "over a root")
    }
}
