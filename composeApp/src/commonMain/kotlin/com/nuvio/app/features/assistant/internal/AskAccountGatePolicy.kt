package com.nuvio.app.features.assistant.internal

import com.nuvio.app.features.assistant.internal.chat.ConnectionUi

/** What the chat page of the Ask panel shows (DR-56 F17). */
internal enum class AskChatPage {
    /** "Ask needs a Tuvora account": no composer, no connect page, nothing sent anywhere. */
    Gate,

    /** The ChatGPT connect screens (first run, connecting, failed, expired). */
    Connect,

    /** The chat. */
    Chat,
}

/**
 * Owner decision A (ASK_SHEET_POLISH_DESIGN.md 4.4): a profile with no Tuvora account is still offered Ask, and the
 * panel says so at the door, before the ChatGPT connect page and before any request. Without a Tuvora session the
 * tools cannot be reached, so a request would spend the viewer's ChatGPT plan on a question that cannot be answered.
 * Pure.
 */
internal object AskAccountGatePolicy {
    fun page(signedInToTuvora: Boolean, connection: ConnectionUi): AskChatPage = when {
        !signedInToTuvora -> AskChatPage.Gate
        connection is ConnectionUi.SignedIn -> AskChatPage.Chat
        else -> AskChatPage.Connect
    }
}
