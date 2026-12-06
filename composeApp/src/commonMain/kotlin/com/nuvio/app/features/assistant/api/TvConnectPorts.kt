package com.nuvio.app.features.assistant.api

import com.nuvio.app.features.assistant.connection.api.ChatGptHandoverRecord
import com.nuvio.app.features.assistant.connection.api.ConnectionError

/**
 * Ports for "Connect a TV" on the signer side (PAIRING_CONTRACT §1, §2). Provided at the composition root; the
 * feature names no foreign object.
 */

/** One TV waiting for ChatGPT (a row of `assistant_pairing_list_open`). [expiresAtMs] is epoch milliseconds. */
data class OpenTvPairing(
    val id: String,
    val tvLabel: String,
    val tvPublicKey: String,
    val code: String,
    val expiresAtMs: Long,
)

enum class DeliverStatus { DELIVERED, ALREADY_DELIVERED, NOT_FOUND, INVALID_ENVELOPE }

enum class RelayFailure {
    /** No Tuvora session (or one the relay refuses, e.g. an OAuth-client token). */
    NOT_SIGNED_IN,
    /** Network down, timeout, server error: worth a Retry. */
    UNREACHABLE,
}

sealed interface RelayResult<out T> {
    data class Ok<T>(val value: T) : RelayResult<T>
    data class Failed(val failure: RelayFailure) : RelayResult<Nothing>
}

/** `assistant_pairing_list_open` and `assistant_pairing_deliver`, scoped by the relay to this Tuvora account. */
interface TvPairingRelayPort {
    suspend fun listOpen(): RelayResult<List<OpenTvPairing>>
    suspend fun deliver(pairingId: String, envelope: String): RelayResult<DeliverStatus>
}

sealed interface TvAuthorization {
    /** [deliver] returned true: the TV has the credential and no copy is left here. */
    data object Delivered : TvAuthorization

    /** The sign-in worked but nothing was delivered; the new grant was revoked and every copy wiped. */
    data object NotDelivered : TvAuthorization

    /** The ChatGPT sign-in did not finish. Nothing was created. */
    data class SignInFailed(val error: ConnectionError) : TvAuthorization
}

/**
 * Runs a NEW, separate ChatGPT authorization for a TV (never this device's own session or tokens), hands the record
 * to [deliver] once, then wipes every copy it held. Whatever [deliver] answers (or throws), nothing is stored.
 */
interface TvAuthorizer {
    suspend fun authorize(deliver: suspend (ChatGptHandoverRecord) -> Boolean): TvAuthorization
}
