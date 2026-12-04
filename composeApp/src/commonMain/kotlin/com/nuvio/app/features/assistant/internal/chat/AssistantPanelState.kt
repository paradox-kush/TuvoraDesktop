package com.nuvio.app.features.assistant.internal.chat

import com.nuvio.app.features.assistant.api.AssistantThread
import com.nuvio.app.features.assistant.api.CollectionPreview
import com.nuvio.app.features.assistant.api.StoredChat

/** Everything the side panel draws. Built only by [AssistantChatController]; the composables read it and call back. */
data class AssistantPanelState(
    val open: Boolean = false,
    /** Panel width in dp (360–560, PATTERN §4.2); ignored while [fullWidth]. */
    val widthDp: Int = AssistantPanelSizing.DEFAULT_WIDTH_DP,
    val fullWidth: Boolean = false,
    val connection: ConnectionUi = ConnectionUi.Checking,
    val screen: PanelScreen = PanelScreen.Chat,
    val thread: AssistantThread? = null,
    /** The working turn's status line (fixed map, §4.1), null when nothing runs. */
    val statusLine: String? = null,
    /** Device-only extras of preview turns, by turn id (the real rendering, the surface to refresh). */
    val previews: Map<String, PreviewExtras> = emptyMap(),
    /** Title art the device's title tools handed out (id → name/poster); empty until those tools exist. */
    val titles: Map<String, TitleArt> = emptyMap(),
    /** Citations of a web-searched answer, by turn id. */
    val sources: Map<String, List<SourceLink>> = emptyMap(),
    val recent: RecentChatsUi = RecentChatsUi.Loading,
    val profileName: String? = null,
    val greeting: String = "",
    /** After E2: "Limit reached · Manage usage" replaces the plan line (§6 "Usage indicator"). */
    val limitReached: Boolean = false,
    /** One line shown at the foot of the panel for a few seconds ("Saved", "Deleted."). */
    val toast: String? = null,
)

object AssistantPanelSizing {
    const val MIN_WIDTH_DP = 360
    const val MAX_WIDTH_DP = 560
    const val DEFAULT_WIDTH_DP = 420

    /** Below this window width the panel overlays the content instead of pushing it (§4.2). */
    const val OVERLAY_BELOW_WINDOW_DP = 900

    fun clamp(widthDp: Int): Int = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
}

sealed interface ConnectionUi {
    /** Reading the stored session (no network). */
    data object Checking : ConnectionUi
    data object SignedOut : ConnectionUi
    /** The browser is open; [sinceMs] for the 30 s "Browser didn't come back?" hint. */
    data class Connecting(val sinceMs: Long) : ConnectionUi
    data class ConnectFailed(val reason: ConnectFailure) : ConnectionUi
    /** The required "You're using your ChatGPT plan" moment, once per connection. */
    data class PlanNotice(val email: String?) : ConnectionUi
    data class SignedIn(val email: String?) : ConnectionUi
    /** ChatGPT ended the session (E4); the chats stay. */
    data object Expired : ConnectionUi
}

enum class ConnectFailure { CANCELLED, TIMED_OUT, NOT_ELIGIBLE, PORT_IN_USE, BROWSER_UNAVAILABLE, NO_SECURE_STORAGE, FAILED }

enum class PanelScreen { Chat, RecentChats, ConfirmDeleteChats, ConfirmDisconnect }

data class PreviewExtras(
    val collections: List<CollectionPreview>,
    val details: List<String>,
    val surface: String,
    val applyTool: String,
)

data class TitleArt(val name: String, val posterUrl: String?)

data class SourceLink(val title: String, val url: String)

sealed interface RecentChatsUi {
    data object Loading : RecentChatsUi
    data class Loaded(val chats: List<StoredChat>) : RecentChatsUi
    /** "Couldn't open your earlier chats." + Try again — never drawn as "No chats yet" (§5). */
    data object Failed : RecentChatsUi
}
