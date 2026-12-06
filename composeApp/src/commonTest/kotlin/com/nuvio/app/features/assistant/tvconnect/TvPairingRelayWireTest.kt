package com.nuvio.app.features.assistant.tvconnect

import com.nuvio.app.features.assistant.api.DeliverStatus
import com.nuvio.app.features.assistant.api.TvPairingRelayWire
import com.nuvio.app.features.assistant.api.TvPairingRelayWire.OpenRow
import com.nuvio.app.features.assistant.api.TvPairingRelayWire.StatusRow
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TvPairingRelayWireTest {
    @Test
    fun postgrestRowsBecomePairingsWithEpochExpiry() {
        val rows = Json { ignoreUnknownKeys = true }.decodeFromString<List<OpenRow>>(
            """[{"id":"00112233-4455-6677-8899-AABBCCDDEEFF","tv_label":"Living room","tv_public_key":"k","code":"4f7k","expires_at":"2026-12-07T10:05:00+00:00"},
               {"id":"x","tv_label":"Broken","tv_public_key":"k","code":"AAAA","expires_at":"not a time"}]""",
        )
        val out = TvPairingRelayWire.openPairings(rows)
        assertEquals(1, out.size, "an unreadable expiry is never offered")
        assertEquals("00112233-4455-6677-8899-aabbccddeeff", out[0].id)
        assertEquals("4F7K", out[0].code)
        assertEquals(1_796_637_900_000L, out[0].expiresAtMs)
    }

    @Test
    fun everyDeliverStatusMapsAndAnUnknownOneIsNeverSuccess() {
        fun s(v: String) = TvPairingRelayWire.deliverStatus(listOf(StatusRow(v)))
        assertEquals(DeliverStatus.DELIVERED, s("delivered"))
        assertEquals(DeliverStatus.ALREADY_DELIVERED, s("already_delivered"))
        assertEquals(DeliverStatus.NOT_FOUND, s("not_found"))
        assertEquals(DeliverStatus.INVALID_ENVELOPE, s("invalid_envelope"))
        assertNull(s("something_new"))
        assertNull(TvPairingRelayWire.deliverStatus(emptyList()))
    }
}
