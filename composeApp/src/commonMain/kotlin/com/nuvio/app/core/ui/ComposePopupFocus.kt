package com.nuvio.app.core.ui

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import com.nuvio.app.controller.ControllerDirection
import com.nuvio.app.controller.ControllerManager

/**
 * Tracks the [FocusManager] of the popup composition that currently owns the screen.
 *
 * Compose popups and modal sheets have their own focus owner; moving focus through the root
 * manager does nothing inside them. While a popup is visible its manager is on top of this stack
 * so the desktop key/gamepad bridge moves focus inside the popup (and Compose scrolls its lists).
 */
internal object ComposePopupFocus {
    private val managers = mutableListOf<FocusManager>()

    val active: FocusManager?
        get() = synchronized(managers) { managers.lastOrNull() }

    fun push(manager: FocusManager) {
        synchronized(managers) {
            managers.removeAll { it === manager }
            managers.add(manager)
        }
    }

    fun pop(manager: FocusManager) {
        synchronized(managers) { managers.removeAll { it === manager } }
    }

    /**
     * Presses the control focused inside the popup. The desktop host installs it (it replays a real
     * Enter key, as the gamepad's A does); elsewhere it stays null and nothing calls it.
     */
    @Volatile
    var activateFocused: (() -> Unit)? = null
}

/**
 * Moves the selection inside the open sheet, for keys a hosting overlay forwarded (the desktop
 * player's controls page holds the keyboard, so a sheet over the player never sees a key). Sheet
 * action rows are driven by the spatial engine (its ring); forms fall back to Compose focus. False
 * when no sheet is open or nothing could move.
 */
fun sheetMoveFocus(direction: FocusDirection): Boolean {
    val manager = ComposePopupFocus.active ?: return false
    val engineDirection = when (direction) {
        FocusDirection.Up -> ControllerDirection.Up
        FocusDirection.Down -> ControllerDirection.Down
        FocusDirection.Left -> ControllerDirection.Left
        FocusDirection.Right -> ControllerDirection.Right
        else -> null
    }
    if (engineDirection != null && ControllerManager.dispatchKeyboardNavigation(engineDirection)) return true
    return runCatching { manager.moveFocus(direction) }.getOrDefault(false)
}

/**
 * Presses the selected control in the open sheet: the row under the spatial ring, else the
 * Compose-focused control. False when no sheet is open or nothing can press it.
 */
fun sheetActivateFocused(): Boolean {
    if (ComposePopupFocus.active == null) return false
    if (ControllerManager.dispatchKeyboardSelect()) return true
    val activate = ComposePopupFocus.activateFocused ?: return false
    activate()
    return true
}
