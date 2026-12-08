package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.internal.AskAccountGatePolicy
import com.nuvio.app.features.assistant.internal.AskChatPage
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.AssistantPanelState
import com.nuvio.app.features.assistant.internal.chat.ConnectionUi
import com.nuvio.app.features.assistant.internal.chat.PanelScreen
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectController

/**
 * The side panel (PATTERN §4.2): header (New chat, Recent chats, width, close), then the connect screens or the
 * thread, the newest reply's chips, the composer and "Using ChatGPT plan · Manage usage". Reads [state], calls
 * [controller]; no I/O here.
 */
@Composable
internal fun AssistantPanel(
    state: AssistantPanelState,
    controller: AssistantChatController,
    modifier: Modifier = Modifier,
    /** Settings › Connect a TV; null where this build has no TV relay. */
    tvConnect: TvConnectController? = null,
    /** F17: this device holds a real Tuvora session. False shows the sign-in gate instead of the connect screens or the chat. */
    signedInToTuvora: Boolean = true,
) {
    val c = MaterialTheme.nuvio.colors
    var tvOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.screen) { if (state.screen != PanelScreen.Settings) tvOpen = false }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 12.dp),
    ) {
        PanelHeader(state, controller, tvOpen) { tvOpen = false }
        Spacer(Modifier.size(6.dp))
        val chatPage = AskAccountGatePolicy.page(signedInToTuvora, state.connection)
        val connected = chatPage == AskChatPage.Chat
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                // The confirms are upstream's dialog (E2) over the screen they came from.
                state.screen == PanelScreen.ConfirmDisconnect -> {
                    SettingsScreen(state, controller)
                    ConfirmDialog(
                        title = AssistantCopy.DISCONNECT_TITLE,
                        body = AssistantCopy.DISCONNECT_BODY,
                        confirm = AssistantCopy.DISCONNECT_CONFIRM,
                        keep = AssistantCopy.DISCONNECT_KEEP,
                        onConfirm = controller::confirmDisconnect,
                        onKeep = controller::backToChat,
                    )
                }
                state.screen == PanelScreen.ConfirmDeleteChats -> {
                    RecentChatsScreen(state, controller)
                    ConfirmDialog(
                        title = AssistantCopy.DELETE_CHATS_TITLE,
                        body = AssistantCopy.deleteChatsBody(state.recentCount(), state.profileName),
                        confirm = AssistantCopy.DELETE_CHATS,
                        keep = AssistantCopy.KEEP_THEM,
                        onConfirm = controller::confirmDeleteChats,
                        onKeep = controller::showRecentChats,
                    )
                }
                state.screen == PanelScreen.RecentChats -> RecentChatsScreen(state, controller)
                state.screen == PanelScreen.Settings && tvOpen && tvConnect != null -> TvConnectScreen(tvConnect)
                state.screen == PanelScreen.Settings -> SettingsScreen(state, controller, onConnectTv = if (tvConnect != null) ({ tvOpen = true }) else null)
                chatPage == AskChatPage.Gate -> AskAccountGate(
                    chatGptConnected = state.connection is ConnectionUi.SignedIn,
                    onSignIn = controller::signInToTuvora,
                    // The draft is kept for the next open in this session.
                    onNotNow = controller::close,
                )
                !connected -> ConnectScreens(state, controller)
                else -> Column(Modifier.fillMaxSize()) {
                    if (state.dataNoticeBanner) {
                        DataNoticeBanner(controller)
                        Spacer(Modifier.size(8.dp))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) { ThreadView(state, controller) }
                }
            }
        }
        if (connected && state.screen == PanelScreen.Chat) {
            Spacer(Modifier.size(10.dp))
            Composer(state, controller)
            Spacer(Modifier.size(8.dp))
            PlanLine(state, controller)
        }
        state.toast?.let { toast ->
            Spacer(Modifier.size(6.dp))
            Text(toast, style = MaterialTheme.typography.labelMedium, color = c.textSecondary, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

private fun AssistantPanelState.recentCount(): Int =
    (recent as? com.nuvio.app.features.assistant.internal.chat.RecentChatsUi.Loaded)?.chats?.size ?: 0

@Composable
private fun PanelHeader(state: AssistantPanelState, controller: AssistantChatController, tvOpen: Boolean, closeTv: () -> Unit) {
    val c = MaterialTheme.nuvio.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.screen == PanelScreen.RecentChats || state.screen == PanelScreen.Settings) {
            HeaderIcon(Icons.AutoMirrored.Rounded.ArrowBack, if (tvOpen) AssistantCopy.SETTINGS else AssistantCopy.BACK_TO_CHAT, if (tvOpen) closeTv else controller::backToChat)
            Text(if (tvOpen) AssistantCopy.CONNECT_A_TV else if (state.screen == PanelScreen.Settings) AssistantCopy.SETTINGS else AssistantCopy.RECENT_CHATS, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.textPrimary)
        } else {
            Text(AssistantCopy.PANEL_TITLE, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.textPrimary)
        }
        Spacer(Modifier.weight(1f))
        if (state.connection is ConnectionUi.SignedIn && state.screen == PanelScreen.Chat) {
            HeaderIcon(Icons.Rounded.Add, AssistantCopy.NEW_CHAT, controller::newChat)
            HeaderIcon(Icons.Rounded.History, AssistantCopy.RECENT_CHATS, controller::showRecentChats)
            HeaderIcon(Icons.Rounded.Settings, AssistantCopy.SETTINGS, controller::showSettings)
        }
        HeaderIcon(
            if (state.fullWidth) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull,
            if (state.fullWidth) AssistantCopy.NARROW else AssistantCopy.WIDEN,
            controller::toggleFullWidth,
        )
        HeaderIcon(Icons.Rounded.Close, AssistantCopy.CLOSE, controller::close)
    }
}

@Composable
private fun HeaderIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    NuvioIconActionButton(icon = icon, contentDescription = label, onClick = onClick)
}

/**
 * The composer (§4.2 keyboard), upstream's text field (C1) with an icon button (B4) to send: Enter sends, Up in an
 * empty box recalls the last message, ⌘/Ctrl+Enter applies the live preview when it is not a delete. While a turn
 * works, Send is Stop; while a save runs, Send does nothing. The field is single-line (C1 as upstream ships it), so
 * Shift+Enter no longer adds a line.
 */
@Composable
private fun Composer(state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    val draft = state.thread?.draft.orEmpty()
    val working = state.thread?.workingTurn != null
    val writing = state.thread?.applyingTurn != null
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.open) { if (state.open) runCatching { focus.requestFocus() } }
    val canSend = draft.isNotBlank() && !writing

    NuvioInputField(
        value = draft,
        onValueChange = controller::draftChanged,
        placeholder = AssistantCopy.COMPOSER_PLACEHOLDER,
        modifier = Modifier
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    e.key == Key.Enter && (e.isMetaPressed || e.isCtrlPressed) -> controller.applyLiveShortcut()
                    e.key == Key.Enter -> { if (!working && !writing) controller.send(); true }
                    e.key == Key.DirectionUp && draft.isEmpty() -> controller.recallLastMessage()
                    else -> false
                }
            },
        trailingContent = {
            NuvioIconActionButton(
                icon = if (working) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                contentDescription = if (working) AssistantCopy.STOP else AssistantCopy.SEND,
                tint = if (working || canSend) c.accent else c.textMuted,
                onClick = { if (working) controller.stop() else if (canSend) controller.send() },
            )
        },
    )
}

/** OpenAI's line, always visible while connected; after E2 it says the limit was reached (§6). */
@Composable
private fun PlanLine(state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(
            (if (state.limitReached) AssistantCopy.LIMIT_LINE else AssistantCopy.PLAN_LINE) + " · ",
            style = MaterialTheme.typography.labelMedium,
            color = c.textMuted,
            maxLines = 1,
            modifier = Modifier.weight(1f, fill = false),
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        LinkText(AssistantCopy.MANAGE_USAGE, controller::openManageUsage)
    }
}

/** A confirm (E2): upstream's dialog, the safe choice first and the destructive one in the destructive button (B5). */
@Composable
internal fun ConfirmDialog(title: String, body: String, confirm: String, keep: String, onConfirm: () -> Unit, onKeep: () -> Unit) {
    DialogSurface(onDismissRequest = onKeep, title = title, message = body) {
        DialogButtons {
            DialogButton(text = keep, onClick = onKeep)
            DialogButton(text = confirm, onClick = onConfirm, style = DialogButtonStyle.Destructive)
        }
    }
}

/** Panel keys that do not belong to the composer: Esc (Stop, else close). */
internal fun Modifier.panelKeys(controller: AssistantChatController): Modifier = onPreviewKeyEvent { e ->
    // Desktop Esc is routed by the app's AWT dispatcher to PlatformBackHandler (see Frame); this catches any other host.
    if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { controller.escape(); true } else false
}

