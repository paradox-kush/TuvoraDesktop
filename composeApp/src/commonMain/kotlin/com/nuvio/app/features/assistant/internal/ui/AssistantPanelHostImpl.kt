package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.app.features.assistant.internal.chat.PickTargets
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nuvio.app.core.contracts.AssistantPanelHost
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.AssistantPanelSizing
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The shell slot: a right-hand panel that pushes the app aside (PATTERN §4.2: 420 dp, resizable 360–560, overlay
 * below 900 dp, full width on demand).
 *
 * The app's content always sits in the same composition slot (the first child of one Row), so opening, resizing or
 * closing the panel never recreates the screen behind it — Home keeps its scroll and the player keeps playing.
 */
internal class AssistantPanelHostImpl(
    private val controller: AssistantChatController,
    /** "Connect a TV" (Settings); null = the row is not offered. */
    private val tvConnect: com.nuvio.app.features.assistant.internal.tvconnect.TvConnectController? = null,
    /** F17: this device holds a real Tuvora session (the gate shows while false). */
    private val signedInToTuvora: StateFlow<Boolean> = MutableStateFlow(true),
    /** F17: "Sign in to Tuvora" was chosen; the controller has already closed the panel. Frame forwards it to the shell. */
    private val signInRequests: SharedFlow<Unit> = MutableSharedFlow(),
) : AssistantPanelHost {
    override val isOpen: StateFlow<Boolean> get() = controller.isOpen

    override fun toggle() = controller.toggle()

    @Composable
    override fun Frame(
        onOpenTitle: (type: String, id: String, name: String) -> Unit,
        onOpenSignIn: () -> Unit,
        content: @Composable () -> Unit,
    ) {
        val state by controller.state.collectAsState()
        val signedIn by signedInToTuvora.collectAsState()
        val openSignIn by rememberUpdatedState(onOpenSignIn)
        LaunchedEffect(Unit) { signInRequests.collect { openSignIn() } }
        // Esc: Stop while working, else close the panel (the chat is kept). Only while the panel is open.
        PlatformBackHandler(enabled = state.open) { controller.escape() }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val overlay = maxWidth < AssistantPanelSizing.OVERLAY_BELOW_WINDOW_DP.dp || state.fullWidth
            // A poster opens its details page behind the panel; a panel that covers the app steps aside first.
            val openPick: (String) -> Unit = { id ->
                PickTargets.of(id, controller.state.value.titles[id])?.let { t ->
                    if (overlay) controller.close()
                    onOpenTitle(t.type, t.id, t.name)
                }
            }
            val target: Dp = when {
                !state.open -> 0.dp
                state.fullWidth -> maxWidth
                else -> minOf(state.widthDp.dp, maxWidth)
            }
            val width by animateDpAsState(target, animationSpec = tween(220), label = "assistant_panel_width")
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                if (!overlay && width > 0.dp) {
                    ResizeHandle(state.widthDp) { controller.setWidth(it) }
                    CompositionLocalProvider(LocalOpenPick provides openPick) { PanelSurface(width, controller, state, signedIn) }
                }
            }
            if (overlay && width > 0.dp) {
                Box(Modifier.align(Alignment.CenterEnd).zIndex(30f).shadow(24.dp)) {
                    CompositionLocalProvider(LocalOpenPick provides openPick) { PanelSurface(width, controller, state, signedIn) }
                }
            }
        }
    }

    @Composable
    private fun PanelSurface(width: Dp, controller: AssistantChatController, state: com.nuvio.app.features.assistant.internal.chat.AssistantPanelState, signedIn: Boolean) {
        val c = MaterialTheme.nuvio.colors
        Box(
            Modifier.width(width).fillMaxHeight().clipToBounds().background(c.background)
                .border(width = 1.dp, color = c.borderSubtle)
                .panelKeys(controller),
        ) {
            // Laid out at the panel's full width while it slides, so text never reflows mid-animation.
            Box(Modifier.width(maxOf(width, AssistantPanelSizing.MIN_WIDTH_DP.dp)).fillMaxHeight()) {
                AssistantPanel(state, controller, tvConnect = tvConnect, signedInToTuvora = signedIn)
            }
        }
    }

    /** Drag to resize between 360 and 560 dp; the grip shows on hover. */
    @Composable
    private fun ResizeHandle(widthDp: Int, onWidth: (Int) -> Unit) {
        val density = LocalDensity.current
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        var current = widthDp
        val drag = rememberDraggableState { deltaPx ->
            val deltaDp = with(density) { deltaPx.toDp().value }
            current = AssistantPanelSizing.clamp((current - deltaDp).toInt())
            onWidth(current)
        }
        Box(
            Modifier.width(6.dp).fillMaxHeight().background(MaterialTheme.nuvio.colors.background).hoverable(hover).draggable(drag, Orientation.Horizontal),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.width(NuvioTokens.Space.s3).height(NuvioTokens.Space.s40).clip(MaterialTheme.nuvio.shapes.chip)
                    .background(if (hovered) MaterialTheme.nuvio.colors.borderDefault else MaterialTheme.nuvio.colors.borderSubtle.copy(alpha = 0f)),
            )
        }
    }

    @Composable
    override fun EntryButton(modifier: Modifier) {
        val open by controller.isOpen.collectAsState()
        // The top-bar layout's "Ask" (DR-47 entry 1, the same entry as the sidebar item): upstream's chip (C5).
        Chip(label = AssistantCopy.ENTRY_LABEL, selected = open, onClick = controller::toggle, modifier = modifier)
    }
}
