package com.nuvio.app.core.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.nuvio.app.controller.ControllerFocusEngine
import com.nuvio.app.controller.ControllerFocusZone
import com.nuvio.app.controller.ControllerManager
import com.nuvio.app.controller.controllerFocusable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Desktop: the player's controls page holds the keyboard, so a sheet over the player (Live TV's
 * channel menu) only gets keys the page forwards. These helpers move and press inside the sheet.
 */
@OptIn(ExperimentalTestApi::class)
class SheetForwardedKeysTest {

    @Test
    fun `forwarded keys move and press inside the open sheet`() = runComposeUiTest {
        var focused = ""
        var pressed = 0
        setContent {
            val manager = LocalFocusManager.current
            DisposableEffect(manager) {
                ComposePopupFocus.push(manager)
                ComposePopupFocus.activateFocused = { pressed++ }
                onDispose {
                    ComposePopupFocus.pop(manager)
                    ComposePopupFocus.activateFocused = null
                }
            }
            Column {
                Box(Modifier.size(40.dp).testTag("first").onFocusChanged { if (it.isFocused) focused = "first" }.focusable())
                Box(Modifier.size(40.dp).testTag("second").onFocusChanged { if (it.isFocused) focused = "second" }.focusable())
            }
        }
        onNodeWithTag("first").requestFocus()

        runOnIdle { assertTrue(sheetMoveFocus(FocusDirection.Down)) }
        runOnIdle {
            assertEquals("second", focused)
            assertTrue(sheetActivateFocused())
            assertEquals(1, pressed)
        }
    }

    @Test
    fun `forwarded keys move the spatial ring over sheet action rows and press the ringed row`() = runComposeUiTest {
        // Sheet action rows (NuvioBottomSheetActionRow) are driven by the spatial engine, not Compose
        // focus: the white ring is the engine's. A forwarded Down must move that ring.
        var selected = ""
        setContent {
            val manager = LocalFocusManager.current
            DisposableEffect(manager) {
                ComposePopupFocus.push(manager)
                onDispose { ComposePopupFocus.pop(manager) }
            }
            Column {
                Box(
                    Modifier.size(width = 200.dp, height = 48.dp)
                        .controllerFocusable(id = "sheet_row_a", zone = ControllerFocusZone.Overlay, groupKey = "bottom_sheet_actions", onSelect = { selected = "a" }),
                )
                Box(
                    Modifier.size(width = 200.dp, height = 48.dp)
                        .controllerFocusable(id = "sheet_row_b", zone = ControllerFocusZone.Overlay, groupKey = "bottom_sheet_actions", onSelect = { selected = "b" }),
                )
            }
        }
        runOnIdle {
            ControllerFocusEngine.deferNavigationToCompose = false
            ControllerManager.notifyNavigationInput()
            assertTrue(ControllerFocusEngine.focusFirstInGroup("bottom_sheet_actions"))
            assertEquals("sheet_row_a", ControllerFocusEngine.focusedNodeId.value)
        }

        runOnIdle { assertTrue(sheetMoveFocus(FocusDirection.Down)) }
        runOnIdle {
            assertEquals("sheet_row_b", ControllerFocusEngine.focusedNodeId.value, "Down moves the ring to the next row")
            assertTrue(sheetActivateFocused())
            assertEquals("b", selected, "Enter presses the ringed row")
        }
    }

    @Test
    fun `with no sheet open the helpers do nothing`() {
        assertFalse(sheetMoveFocus(FocusDirection.Down))
        assertFalse(sheetActivateFocused())
    }
}
