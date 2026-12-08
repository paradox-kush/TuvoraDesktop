package com.nuvio.app.features.assistant.internal.tvconnect

import com.nuvio.app.features.assistant.internal.pairing.PairingCodes

/**
 * Desktop's "Connect a TV" page wording. Lines PAIRING_CONTRACT / PATTERN §4.5 give verbatim live in `AssistantCopy`
 * (CONNECT_A_TV, PAIRING_CHECK_CODE, PAIRING_EXPIRED, pairingConfirmTitle, ...). Everything here is Desktop-specific
 * and OWNER-TO-CONFIRM: no source fixes these words yet. DR-46 (what happened + Retry), DR-49 (no jokes).
 */
internal object TvConnectCopy {
    const val SETTINGS_ROW_BODY = "Give a TV its own ChatGPT connection, using this computer for the sign-in."
    const val INTRO = "Pick the TV that is showing a code, or type the code. This gives the TV its own ChatGPT connection."
    const val NONE_OPEN_TITLE = "No TV is waiting"
    const val NONE_OPEN_BODY = "On your TV, open Ask and choose Connect ChatGPT. It shows a code. Then check again here."
    const val CHECK_AGAIN = "Check again"
    const val TYPE_CODE_LABEL = "Or type the code from your TV"
    const val CODE_PLACEHOLDER = "4F7K"
    const val CONNECT = "Connect"
    const val CODE_NOT_FOUND = "No TV is showing that code. Check it on your TV. A code lasts 5 minutes."

    const val CONFIRM_BODY = "This gives the TV its own connection. It uses your ChatGPT plan, and this computer keeps nothing of it."
    /** PAIRING_CONTRACT §4: the code path trusts our server, so it must not claim "even Tuvora can't read it". */
    const val PRIVACY = "The connection goes straight to your TV, encrypted. Tuvora's servers only pass it along."
    const val CONTINUE = "Continue with ChatGPT"
    const val CANCEL = "Cancel"
    const val BACK = "Back"

    fun authorizingBody(tv: String) = "Finish signing in to ChatGPT in your browser. It will be connected to $tv, not to this computer."
    const val SENDING = "Sending it to your TV…"
    fun sent(tv: String) = "Sent to $tv. You can carry on at the TV."

    const val LOAD_FAILED_TITLE = "Couldn't look for your TVs"
    const val LOAD_FAILED_BODY = "Tuvora didn't answer. Nothing was connected."

    const val UNREACHABLE_TITLE = "Couldn't reach Tuvora"
    const val UNREACHABLE_BODY = "The connection didn't get to your TV. Nothing was connected, and the sign-in was removed."
    const val NOT_SIGNED_IN_TITLE = "Sign in to Tuvora first"
    const val NOT_SIGNED_IN_BODY = "Connecting a TV needs this computer signed in to the same Tuvora account as the TV. Nothing was connected."
    const val ALREADY_TITLE = "That TV is already connected"
    const val ALREADY_BODY = "Something else already sent it a connection. Nothing more was sent."
    const val REFUSED_TITLE = "Couldn't send it to your TV"
    const val REFUSED_BODY = "Tuvora wouldn't pass it along. Nothing was connected, and the sign-in was removed."

    fun codeShown(code: String): String = code.chunked(PairingCodes.LENGTH).joinToString(" ")
}
