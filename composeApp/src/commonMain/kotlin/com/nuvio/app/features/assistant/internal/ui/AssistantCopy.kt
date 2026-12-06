package com.nuvio.app.features.assistant.internal.ui

import com.nuvio.app.features.assistant.api.AssistantFailure
import com.nuvio.app.features.assistant.api.FailureAction
import com.nuvio.app.features.assistant.api.FailureCopy
import com.nuvio.app.features.assistant.internal.chat.ConnectFailure

/**
 * The words of PATTERN §4.1, §5 and §6. Tone (D45): sentence one may smile; the fact and the action are plain.
 * English only for now (the Assistant is held for release; strings move to resources with the copy review).
 */
internal object AssistantCopy {
    const val PANEL_TITLE = "Assistant"
    const val ENTRY_LABEL = "Ask"
    const val COMPOSER_PLACEHOLDER = "Ask Tuvora…"
    const val PLAN_LINE = "Using ChatGPT plan"
    const val MANAGE_USAGE = "Manage usage"
    const val LIMIT_LINE = "Limit reached"
    const val NEW_CHAT = "New chat"
    const val RECENT_CHATS = "Recent chats"
    const val CLOSE = "Close"
    const val WIDEN = "Full width"
    const val NARROW = "Side panel"
    const val SEND = "Send"
    const val STOP = "Stop"

    // Connect (§4.1 first run, §4.2 sign-in)
    const val CONNECT_TITLE = "Tuvora Assistant"
    const val CONNECT_BODY = "Tell Tuvora what you want — a collection, a tidier Home, a Live TV clean-up — and it sets it up. You check every change before it's saved."
    val CONNECT_POINTS = listOf(
        "Runs on your own ChatGPT plan. Tuvora doesn't charge for it.",
        "Needs a paid ChatGPT plan (Plus or Pro).",
        "Your request and the lists it reads go to OpenAI. Your ChatGPT sign-in stays on this computer.",
    )
    const val CONTINUE_WITH_CHATGPT = "Continue with ChatGPT"
    const val NOT_NOW = "Not now"
    const val CONNECTING_TITLE = "Finish signing in in your browser"
    const val CONNECTING_BODY = "We'll wait here. Nothing is connected until ChatGPT sends you back."
    const val CONNECTING_SLOW = "Browser didn't come back? Close this and try again; the sign-in page can be reopened."
    const val CANCEL = "Cancel"
    const val TRY_AGAIN = "Try again"
    const val PLAN_NOTICE_TITLE = "You're using your ChatGPT plan"
    const val PLAN_NOTICE_BODY = "Requests from Tuvora count toward your ChatGPT plan's usage, the same as ChatGPT itself. You can check it any time under Manage usage."
    const val GOT_IT = "Got it"

    /** The data-use notice (§4.6, owner decision 2026-12-06): stated once at connect; connecting is the consent. */
    const val DATA_NOTICE =
        "To answer, the assistant uses the current profile's watch history, progress and collections. Only what a question " +
            "needs is sent to ChatGPT, on your plan. You can turn this off any time in Assistant settings."
    const val DATA_NOTICE_BANNER_TITLE = "The assistant now uses what you watch"
    const val SETTINGS = "Assistant settings"
    const val SETTINGS_WATCH_TITLE = "Use this profile's watch history"
    const val SETTINGS_WATCH_BODY =
        "Lets the assistant use the current profile's watch history and progress to pick and answer. Off: it never reads them."
    const val SIGNED_IN_AS = "Signed in as"
    const val DISCONNECT = "Disconnect ChatGPT"
    const val EXPIRED_TITLE = "ChatGPT signed you out"
    const val EXPIRED_BODY = "The connection on this computer expired or was removed in ChatGPT. Reconnect and you can carry on; your chats are still here."

    fun connectFailure(reason: ConnectFailure): Pair<String, String> = when (reason) {
        ConnectFailure.CANCELLED -> "No worries" to "You closed the ChatGPT sign-in. Nothing was connected."
        ConnectFailure.TIMED_OUT -> "That took too long" to "We stopped waiting after 5 minutes. Nothing was connected."
        ConnectFailure.NOT_ELIGIBLE -> failureTitle(FailureCopy.E1_NOT_ELIGIBLE) to failureBody(FailureCopy.E1_NOT_ELIGIBLE, null)
        ConnectFailure.PORT_IN_USE -> "Another app is in the way" to "The sign-in needs a local port that another app is using right now. Close other sign-ins and try again. Nothing was connected."
        ConnectFailure.BROWSER_UNAVAILABLE -> "Couldn't open your browser" to "The sign-in happens in your own browser, and none opened. Nothing was connected."
        ConnectFailure.NO_SECURE_STORAGE -> "Nowhere safe to keep the sign-in" to "This computer's keychain didn't let us store it, and we never keep it in plain text. Nothing was connected."
        ConnectFailure.FAILED -> "That didn't connect" to "ChatGPT's sign-in didn't finish on our side. Nothing was connected."
    }

    // Disconnect / Delete chats (§7: full confirmation screens, not AlertDialogs)
    const val DISCONNECT_TITLE = "Disconnect ChatGPT from this computer?"
    const val DISCONNECT_BODY = "The assistant stops working here until you connect again. Your collections, changes and chats stay."
    const val DISCONNECT_CONFIRM = "Disconnect"
    const val DISCONNECT_KEEP = "Keep connected"
    const val DELETE_CHATS = "Delete chats"
    const val DELETE_CHATS_TITLE = "Delete all chats on this computer?"
    fun deleteChatsBody(count: Int, profile: String?): String =
        "This removes $count ${if (count == 1) "chat" else "chats"}${profile?.let { " for $it" }.orEmpty()}. Changes you already applied stay."
    const val KEEP_THEM = "Keep them"
    const val NO_RECENT_CHATS = "No chats yet. They're kept on this computer only."
    const val RECENT_FAILED = "Couldn't open your earlier chats."
    const val DELETE_THIS_CHAT = "Delete this chat"
    const val BACK_TO_CHAT = "Back to chat"

    // Thread (§2.2, §3.0, §5)
    const val STOPPED = "Stopped. Nothing was changed."
    const val STOPPED_LEFT = "Stopped when you left. Nothing was changed."
    const val ASK_AGAIN = "Ask again"
    const val NOTHING_TO_DO = "Already sorted. That's how it is right now, so there's nothing to change."
    const val NO_MATCHES_TITLE = "Nothing fits all of that"
    fun noMatchesBody(criteria: List<String>) =
        "We looked for ${criteria.joinToString(" · ").ifBlank { "that" }} and no real title matched every part. Loosen one and try again."
    const val CUT = "That's as far as it got."
    const val TRIMMED = "Earlier messages were removed to save space."
    const val NEW_REPLY_BELOW = "New reply below"
    const val IN_ASSISTANTS_WORDS = "In the assistant's words."
    const val SAVE_AS_COLLECTION = "Save as a collection"

    // Preview (§3.0.1)
    const val APPLY = "Apply"
    const val APPLYING = "Saving…"
    const val FOOTNOTE = "Nothing changes until you press Apply."
    const val DESTRUCTIVE_FOOTNOTE = "This can't be undone. Type delete to confirm."
    const val DESTRUCTIVE_WORD = "delete"
    const val KEEP_IT = "Keep it"
    const val REPLACED = "Replaced"
    const val REPLACED_LINE = "A newer preview is below."
    const val KEPT = "Kept"
    const val KEPT_LINE = "Nothing was changed."
    const val EXPIRED = "Expired"
    const val EXPIRED_LINE = "This preview is from an earlier chat and can't be applied. Ask again for a fresh one."
    const val APPLIED = "Applied"
    const val UNDONE = "Undone"
    const val DONE = "Done. It's on all your devices."
    const val DONE_SYNC = "Give the others a moment to sync."
    const val UNDO = "Undo"
    const val NOW = "Now"

    /** "Season 2 · Episode 4 of 10", "Episode 4", or "40% watched" (all from watch_progress, never the model). */
    fun progressLine(p: com.nuvio.app.features.assistant.internal.device.ProgressAnswer): String = when {
        p.finished && p.episode == null -> "Finished"
        p.season != null && p.episode != null && p.episodesInSeason != null -> "Season ${p.season} · Episode ${p.episode} of ${p.episodesInSeason}"
        p.season != null && p.episode != null -> "Season ${p.season} · Episode ${p.episode}"
        else -> "${p.percent}% watched"
    }

    fun episodesLeft(n: Int): String = when (n) {
        0 -> "Last episode of the season"
        1 -> "1 episode left"
        else -> "$n episodes left"
    }
    const val UNDO_DONE = "Put back. As you were."
    const val STALE_TITLE = "Something changed while we were looking"
    const val STALE_BODY = "This was edited after the first preview was made — maybe on another device. Here's the fresh version. Nothing has been saved yet."
    const val COVERS_ON_APPLY = "Cover appears once saved"

    fun failureTitle(copy: FailureCopy): String = when (copy) {
        FailureCopy.E1_NOT_ELIGIBLE -> "This needs a paid ChatGPT plan"
        FailureCopy.E2_USAGE_LIMIT -> "ChatGPT says you've hit your limit"
        FailureCopy.E3_UNAVAILABLE, FailureCopy.X1_REQUEST_REFUSED -> "ChatGPT isn't answering"
        FailureCopy.E4_SIGNED_OUT -> EXPIRED_TITLE
        FailureCopy.E5_OFFLINE -> "You're offline"
        FailureCopy.E6_STALLED -> "That went quiet"
        FailureCopy.E7_TOO_BIG -> "That turned into a big job"
        FailureCopy.T1_RATE_LIMITED -> "Easy, tiger"
        FailureCopy.T2_TUVORA_DOWN -> "Tuvora's server didn't answer"
        FailureCopy.T3_PROVIDER_UNREACHABLE -> "Couldn't reach your playlist or add-on"
        FailureCopy.T4_PROVIDER_REFUSED -> "Your playlist turned us away"
        FailureCopy.T5_NOT_EDITABLE -> "These collections can't be edited here"
        FailureCopy.T6_TOO_MUCH -> "That's more than fits"
        FailureCopy.T7_NOT_IN_REGION -> "That service isn't listed there"
        FailureCopy.T8_TITLE_DATABASE -> "Couldn't reach the title database"
        FailureCopy.G1_SCRAMBLED -> "That answer came out scrambled"
        FailureCopy.U1_UNDO_CHANGED -> "Couldn't put it back"
    }

    fun failureBody(copy: FailureCopy, failure: AssistantFailure?): String = when (copy) {
        FailureCopy.E1_NOT_ELIGIBLE -> "Your ChatGPT account connected fine, but it's on the free plan, and OpenAI only lets paid plans (Plus or Pro) power other apps. Nothing is wrong with Tuvora or your account."
        FailureCopy.E2_USAGE_LIMIT -> "Your plan's usage for this window is used up — ChatGPT and every app on your plan share it. It usually resets within 5 hours. Your request is still here."
        FailureCopy.E3_UNAVAILABLE, FailureCopy.X1_REQUEST_REFUSED -> "OpenAI's side is having a moment. Nothing was changed."
        FailureCopy.E4_SIGNED_OUT -> "The connection on this computer expired or was removed in ChatGPT. Reconnect and you can carry on; your request is still here."
        FailureCopy.E5_OFFLINE -> "The assistant needs the internet for both ChatGPT and Tuvora. Nothing was changed."
        FailureCopy.E6_STALLED -> "We stopped waiting after 25 seconds without a reply. Nothing was changed."
        FailureCopy.E7_TOO_BIG -> "It took more steps than one request is allowed. Nothing was changed. Try asking for a smaller piece."
        FailureCopy.T1_RATE_LIMITED -> "That's a lot of requests in a short time. Try again in ${failure?.retryAfterSeconds ?: 30} seconds."
        FailureCopy.T2_TUVORA_DOWN -> "That's on us, not ChatGPT. Nothing was changed."
        FailureCopy.T3_PROVIDER_UNREACHABLE -> "It didn't answer when we asked for its list, so there was nothing to work from. Nothing was changed."
        FailureCopy.T4_PROVIDER_REFUSED -> "It refused the sign-in details saved for it. Check the playlist in IPTV settings."
        FailureCopy.T5_NOT_EDITABLE -> "They're managed somewhere else, so nothing here can change them."
        FailureCopy.T6_TOO_MUCH -> "That's more than one change can hold. Try a smaller change."
        FailureCopy.T7_NOT_IN_REGION -> "So a tab for it would be empty there."
        FailureCopy.T8_TITLE_DATABASE -> "It didn't answer, so there were no real titles to show, and we don't show made-up ones. Nothing was changed."
        FailureCopy.G1_SCRAMBLED -> "ChatGPT replied, but not in a shape Tuvora can draw, and we don't show half an answer as if it were whole. Nothing was changed."
        FailureCopy.U1_UNDO_CHANGED -> "It changed after you applied it, so Undo would take away more than this change. Nothing was changed; edit it under Collections."
    }

    fun action(action: FailureAction): String = when (action) {
        FailureAction.TRY_AGAIN -> TRY_AGAIN
        FailureAction.EDIT_REQUEST -> "Edit request"
        FailureAction.SEE_PLANS -> "See ChatGPT plans"
        FailureAction.DISCONNECT -> DISCONNECT
        FailureAction.MANAGE_USAGE -> MANAGE_USAGE
        FailureAction.CONTINUE_WITH_CHATGPT -> CONTINUE_WITH_CHATGPT
        FailureAction.OPEN_PLAYLIST_SETTINGS -> "Edit request"
        FailureAction.PICK_ANOTHER_COUNTRY -> "Pick another country"
        FailureAction.OK -> "OK"
    }
}
