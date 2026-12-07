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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.WorkspacePremium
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.AssistantPanelState
import com.nuvio.app.features.assistant.internal.chat.ConnectFailure
import com.nuvio.app.features.assistant.internal.chat.ConnectionUi
import com.nuvio.app.features.assistant.internal.chat.RecentChatsUi
import kotlinx.coroutines.delay
import kotlinx.datetime.toLocalDateTime

/** Disconnected, Connecting, ConnectFailed, PlanNotice and Expired (PATTERN §2.1, §4.1 first run, §4.2 sign-in). */
@Composable
internal fun ConnectScreens(state: AssistantPanelState, controller: AssistantChatController) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when (val connection = state.connection) {
            ConnectionUi.Checking -> Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) {
                NuvioLoadingIndicator(size = 32.dp)
            }
            ConnectionUi.SignedOut -> FirstRun(controller)
            is ConnectionUi.Connecting -> Connecting(connection, controller)
            is ConnectionUi.ConnectFailed -> ConnectFailed(connection.reason, controller)
            is ConnectionUi.PlanNotice -> PlanNotice(connection.email, controller)
            ConnectionUi.Expired -> {
                Title(AssistantCopy.EXPIRED_TITLE)
                Body(AssistantCopy.EXPIRED_BODY)
                NuvioPrimaryButton(AssistantCopy.CONTINUE_WITH_CHATGPT, onClick = controller::connect)
            }
            is ConnectionUi.SignedIn -> Unit
        }
    }
}

@Composable
private fun FirstRun(controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Box(
        Modifier.size(NuvioTokens.Space.s56).clip(MaterialTheme.nuvio.shapes.compactCard).background(c.surfaceCard),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = c.accent, modifier = Modifier.size(26.dp)) }
    Title(AssistantCopy.CONNECT_TITLE)
    Body(AssistantCopy.CONNECT_BODY)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        val icons = listOf(Icons.Rounded.Payments, Icons.Rounded.WorkspacePremium, Icons.Rounded.Lock)
        AssistantCopy.CONNECT_POINTS.forEachIndexed { i, point ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(icons[i], contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp).padding(top = 1.dp))
                Text(point, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
        }
    }
    Spacer(Modifier.size(4.dp))
    NuvioPrimaryButton(AssistantCopy.CONTINUE_WITH_CHATGPT, onClick = controller::connect)
    QuietButton(AssistantCopy.NOT_NOW, onClick = controller::close, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Connecting(connection: ConnectionUi.Connecting, controller: AssistantChatController) {
    var slow by remember(connection.sinceMs) { mutableStateOf(false) }
    LaunchedEffect(connection.sinceMs) { delay(30_000); slow = true }
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) { NuvioLoadingIndicator(size = 32.dp) }
    Title(AssistantCopy.CONNECTING_TITLE)
    Body(AssistantCopy.CONNECTING_BODY)
    if (slow) Body(AssistantCopy.CONNECTING_SLOW, muted = true)
    QuietButton(AssistantCopy.CANCEL, onClick = controller::cancelConnect, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun ConnectFailed(reason: ConnectFailure, controller: AssistantChatController) {
    val (title, body) = AssistantCopy.connectFailure(
        reason,
        waitMinutes = com.nuvio.app.features.assistant.internal.AssistantDeadlines.connectWaitMs(
            com.nuvio.app.features.assistant.internal.AssistantDeadlines.ConnectSurface.DESKTOP,
        ) / 60_000L,
    )
    Title(title)
    Body(body)
    if (reason == ConnectFailure.NOT_ELIGIBLE) {
        // E1: retrying cannot help.
        NuvioPrimaryButton("See ChatGPT plans", onClick = { controller.failureAction("", com.nuvio.app.features.assistant.api.FailureAction.SEE_PLANS) })
        QuietButton(AssistantCopy.NOT_NOW, onClick = controller::backToConnect, modifier = Modifier.fillMaxWidth())
    } else {
        NuvioPrimaryButton(
            if (reason == ConnectFailure.CANCELLED) AssistantCopy.CONTINUE_WITH_CHATGPT else AssistantCopy.RETRY,
            onClick = controller::connect,
        )
        QuietButton(AssistantCopy.NOT_NOW, onClick = controller::backToConnect, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PlanNotice(email: String?, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Title(AssistantCopy.PLAN_NOTICE_TITLE)
    Body(AssistantCopy.PLAN_NOTICE_BODY)
    Body(AssistantCopy.DATA_NOTICE)
    if (email != null) Text("${AssistantCopy.SIGNED_IN_AS} $email", style = MaterialTheme.typography.labelMedium, color = c.textMuted)
    NuvioPrimaryButton(AssistantCopy.GOT_IT, onClick = controller::dismissPlanNotice)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { LinkText(AssistantCopy.MANAGE_USAGE, controller::openManageUsage) }
}

/** Assistant settings (§4.6): the one switch for watch data. Consent itself was given at connect. */
@Composable
internal fun SettingsScreen(state: AssistantPanelState, controller: AssistantChatController, onConnectTv: (() -> Unit)? = null) {
    val c = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(AssistantCopy.SETTINGS_WATCH_TITLE, style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
                Body(AssistantCopy.SETTINGS_WATCH_BODY, muted = true)
            }
            androidx.compose.material3.Switch(checked = state.watchSharingOn, onCheckedChange = controller::setWatchSharing)
        }
        if (onConnectTv != null) {
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.nuvio.shapes.compactCard).clickable(onClick = onConnectTv).padding(vertical = 4.dp)) {
                Text(AssistantCopy.CONNECT_A_TV, style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
                Body(com.nuvio.app.features.assistant.internal.tvconnect.TvConnectCopy.SETTINGS_ROW_BODY, muted = true)
            }
        }
    }
}

/** The one-time data-use notice for a connection made before the connect screen named it (§4.6). Not per question. */
@Composable
internal fun DataNoticeBanner(controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Column(
        Modifier.fillMaxWidth().background(c.surfaceCard, MaterialTheme.nuvio.shapes.compactCard).padding(NuvioTokens.Space.s12),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(AssistantCopy.DATA_NOTICE_BANNER_TITLE, style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
        Body(AssistantCopy.DATA_NOTICE, muted = true)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            LinkText(AssistantCopy.GOT_IT, controller::dismissDataNotice)
            LinkText(AssistantCopy.SETTINGS, controller::showSettings)
        }
    }
}

/** Recent chats on this computer, for this profile (D41): first message and date; delete one; Delete chats. */
@Composable
internal fun RecentChatsScreen(state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val recent = state.recent) {
            RecentChatsUi.Loading -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { NuvioLoadingIndicator(size = 28.dp) }
            RecentChatsUi.Failed -> {
                Body(AssistantCopy.RECENT_FAILED)
                QuietButton(AssistantCopy.RETRY, onClick = { controller.retryRecentChats() })
            }
            is RecentChatsUi.Loaded -> {
                if (recent.chats.isEmpty()) {
                    Body(AssistantCopy.NO_RECENT_CHATS, muted = true)
                } else {
                    recent.chats.forEach { chat ->
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.nuvio.shapes.compactCard).clickable { controller.openChat(chat.id) }
                                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(chat.title, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(chatDate(chat.lastMessageAtMs), style = MaterialTheme.typography.labelMedium, color = c.textMuted)
                            }
                            NuvioIconActionButton(
                                icon = Icons.Rounded.Delete,
                                contentDescription = AssistantCopy.DELETE_THIS_CHAT,
                                tint = c.textMuted,
                                onClick = { controller.deleteChat(chat.id) },
                            )
                        }
                    }
                    Spacer(Modifier.size(12.dp))
                    DialogButton(
                        text = AssistantCopy.DELETE_CHATS,
                        onClick = controller::askDeleteChats,
                        style = DialogButtonStyle.Destructive,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.nuvio.colors.textPrimary)
}

@Composable
internal fun Body(text: String, muted: Boolean = false) {
    val c = MaterialTheme.nuvio.colors
    Text(text, style = MaterialTheme.typography.bodyLarge, color = if (muted) c.textMuted else c.textSecondary)
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "4 Dec" in the computer's own time zone. */
@OptIn(kotlin.time.ExperimentalTime::class)
internal fun chatDate(epochMs: Long): String {
    val date = kotlin.time.Instant.fromEpochMilliseconds(epochMs)
        .toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date
    return "${date.day} ${MONTHS[date.month.ordinal]}"
}
