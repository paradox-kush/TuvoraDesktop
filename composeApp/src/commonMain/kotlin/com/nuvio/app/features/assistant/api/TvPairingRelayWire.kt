package com.nuvio.app.features.assistant.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The wire shapes of the relay RPCs (nuvio-backend `assistant_pairings`), kept pure so the composition root's
 * Supabase call is only transport. PostgREST returns `returns table` as a JSON array of one object per row.
 */
object TvPairingRelayWire {
    const val LIST_OPEN = "assistant_pairing_list_open"
    const val DELIVER = "assistant_pairing_deliver"

    @Serializable
    data class OpenRow(
        val id: String,
        @SerialName("tv_label") val tvLabel: String,
        @SerialName("tv_public_key") val tvPublicKey: String,
        val code: String,
        @SerialName("expires_at") val expiresAt: String,
    )

    @Serializable
    data class StatusRow(val status: String)

    /** Rows with an unreadable expiry are dropped: a TV we cannot time is never offered. */
    @OptIn(ExperimentalTime::class)
    fun openPairings(rows: List<OpenRow>): List<OpenTvPairing> = rows.mapNotNull { r ->
        val expires = runCatching { Instant.parse(r.expiresAt).toEpochMilliseconds() }.getOrNull() ?: return@mapNotNull null
        OpenTvPairing(r.id.lowercase(), r.tvLabel, r.tvPublicKey, r.code.uppercase(), expires)
    }

    /** Null for a status this client does not know (the caller treats it as an unreachable relay, never as success). */
    fun deliverStatus(rows: List<StatusRow>): DeliverStatus? = when (rows.firstOrNull()?.status) {
        "delivered" -> DeliverStatus.DELIVERED
        "already_delivered" -> DeliverStatus.ALREADY_DELIVERED
        "not_found" -> DeliverStatus.NOT_FOUND
        "invalid_envelope" -> DeliverStatus.INVALID_ENVELOPE
        else -> null
    }
}
