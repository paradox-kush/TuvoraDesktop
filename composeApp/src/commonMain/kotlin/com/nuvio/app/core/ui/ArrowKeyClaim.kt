package com.nuvio.app.core.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged

/**
 * The focused component that moves its own cursor with the arrow keys, if any.
 *
 * Compose's focus search only jumps between focusable items. A grid that keeps a cursor inside one
 * focus target (the Live TV guide: channel rows by programme times) needs the arrows first. The
 * desktop key and gamepad bridge offers each arrow here before it moves Compose focus. The handler
 * answers false at its edge, and focus then moves on as usual.
 */
internal object ArrowKeyClaim {
    @Volatile
    var handler: ((FocusDirection) -> Boolean)? = null
}

/**
 * While this focus target is focused, arrows go to [onArrow] first; it returns true when it used
 * the key. Put it before the `focusable()` it belongs to. Touch platforms never call it.
 */
fun Modifier.nuvioClaimArrowKeys(onArrow: (FocusDirection) -> Boolean): Modifier = composed {
    val latest by rememberUpdatedState(onArrow)
    val handler = remember { { direction: FocusDirection -> latest(direction) } }
    DisposableEffect(handler) {
        onDispose { if (ArrowKeyClaim.handler === handler) ArrowKeyClaim.handler = null }
    }
    onFocusChanged { state ->
        if (state.isFocused) {
            ArrowKeyClaim.handler = handler
        } else if (ArrowKeyClaim.handler === handler) {
            ArrowKeyClaim.handler = null
        }
    }
}
