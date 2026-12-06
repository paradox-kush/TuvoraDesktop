package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.AssistantPanelState
import com.nuvio.app.features.assistant.internal.chat.ConnectionUi
import com.nuvio.app.features.assistant.internal.chat.PanelScreen

/**
 * The side panel (PATTERN §4.2): header (New chat, Recent chats, width, close), then the connect screens or the
 * thread, the newest reply's chips, the composer and "Using ChatGPT plan · Manage usage". Reads [state], calls
 * [controller]; no I/O here.
 */
@Composable
internal fun AssistantPanel(state: AssistantPanelState, controller: AssistantChatController, modifier: Modifier = Modifier) {
    val c = MaterialTheme.nuvio.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 12.dp),
    ) {
        PanelHeader(state, controller)
        Spacer(Modifier.size(6.dp))
        val connected = state.connection is ConnectionUi.SignedIn
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.screen == PanelScreen.ConfirmDisconnect -> ConfirmScreen(
                    title = AssistantCopy.DISCONNECT_TITLE,
                    body = AssistantCopy.DISCONNECT_BODY,
                    confirm = AssistantCopy.DISCONNECT_CONFIRM,
                    keep = AssistantCopy.DISCONNECT_KEEP,
                    onConfirm = controller::confirmDisconnect,
                    onKeep = controller::backToChat,
                )
                state.screen == PanelScreen.ConfirmDeleteChats -> ConfirmScreen(
                    title = AssistantCopy.DELETE_CHATS_TITLE,
                    body = AssistantCopy.deleteChatsBody(state.recentCount(), state.profileName),
                    confirm = AssistantCopy.DELETE_CHATS,
                    keep = AssistantCopy.KEEP_THEM,
                    onConfirm = controller::confirmDeleteChats,
                    onKeep = controller::showRecentChats,
                )
                state.screen == PanelScreen.RecentChats -> RecentChatsScreen(state, controller)
                state.screen == PanelScreen.Settings -> SettingsScreen(state, controller)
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
private fun PanelHeader(state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.screen == PanelScreen.RecentChats || state.screen == PanelScreen.Settings) {
            HeaderIcon(Icons.AutoMirrored.Rounded.ArrowBack, AssistantCopy.BACK_TO_CHAT, controller::backToChat)
            Text(if (state.screen == PanelScreen.Settings) AssistantCopy.SETTINGS else AssistantCopy.RECENT_CHATS, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.textPrimary)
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
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.nuvio.colors.textPrimary, modifier = Modifier.size(20.dp))
    }
}

/**
 * The composer (§4.2 keyboard): Enter sends, Shift+Enter is a new line, Up in an empty box recalls the last message,
 * ⌘/Ctrl+Enter applies the live preview when no guard is needed. While a turn works, Send is Stop; while a save runs,
 * Send is off.
 */
@Composable
private fun Composer(state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    val draft = state.thread?.draft.orEmpty()
    val working = state.thread?.workingTurn != null
    val writing = state.thread?.applyingTurn != null
    var field by remember { mutableStateOf(TextFieldValue(draft)) }
    if (field.text != draft) field = TextFieldValue(draft, TextRange(draft.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.open) { if (state.open) runCatching { focus.requestFocus() } }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(c.surfaceCard)
            .border(1.dp, c.borderSubtle, RoundedCornerShape(18.dp))
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
            if (draft.isEmpty()) {
                Text(AssistantCopy.COMPOSER_PLACEHOLDER, style = MaterialTheme.typography.bodyLarge, color = c.textMuted)
            }
            BasicTextField(
                value = field,
                onValueChange = { next -> field = next; controller.draftChanged(next.text) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.accent),
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            e.key == Key.Enter && (e.isMetaPressed || e.isCtrlPressed) -> controller.applyLiveShortcut()
                            e.key == Key.Enter && e.isShiftPressed -> false
                            e.key == Key.Enter -> { if (!working && !writing) controller.send(); true }
                            e.key == Key.DirectionUp && field.text.isEmpty() -> controller.recallLastMessage()
                            else -> false
                        }
                    },
            )
        }
        val canSend = draft.isNotBlank() && !writing
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (working || canSend) c.accent else c.surfaceElevated)
                .clickable(enabled = working || canSend) { if (working) controller.stop() else controller.send() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (working) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                contentDescription = if (working) AssistantCopy.STOP else AssistantCopy.SEND,
                tint = if (working || canSend) c.onAccent else c.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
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

/** A full confirmation screen inside the panel (§7: never an AlertDialog). */
@Composable
internal fun ConfirmScreen(title: String, body: String, confirm: String, keep: String, onConfirm: () -> Unit, onKeep: () -> Unit) {
    val c = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxSize().padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.textPrimary)
        Text(body, style = MaterialTheme.typography.bodyLarge, color = c.textSecondary)
        Spacer(Modifier.size(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // "Keep" is the safe default and comes first.
            com.nuvio.app.core.ui.NuvioPrimaryButton(text = keep, onClick = onKeep, modifier = Modifier.weight(1f))
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
                    .border(1.dp, c.danger.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                    .clickable(onClick = onConfirm),
                contentAlignment = Alignment.Center,
            ) { Text(confirm, style = MaterialTheme.typography.titleMedium, color = c.danger) }
        }
    }
}

/** Panel keys that do not belong to the composer: Esc (Stop, else close). */
internal fun Modifier.panelKeys(controller: AssistantChatController): Modifier = onPreviewKeyEvent { e ->
    // Desktop Esc is routed by the app's AWT dispatcher to PlatformBackHandler (see Frame); this catches any other host.
    if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { controller.escape(); true } else false
}

