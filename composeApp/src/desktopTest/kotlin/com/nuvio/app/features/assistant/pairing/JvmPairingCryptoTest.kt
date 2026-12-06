package com.nuvio.app.features.assistant.pairing

import com.nuvio.app.features.assistant.connection.internal.JvmPairingCrypto
import com.nuvio.app.features.assistant.internal.pairing.EnvelopeResult
import com.nuvio.app.features.assistant.internal.pairing.PairingEnvelope
import com.nuvio.app.features.assistant.connection.internal.Base64Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmPairingCryptoTest {
    private val crypto = JvmPairingCrypto()

    @Test
    fun theJdkPrimitivesPassTheSharedConformanceVector() {
        PairingCryptoConformance.checkAll(crypto)
    }

    @Test
    fun aFreshSignerSealsAndAFreshTvOpensWithRealPrimitives() {
        val tv = crypto.generateKeyPair()
        val id = "11111111-2222-4333-8444-555555555555"
        val sealed = PairingEnvelope.seal(crypto, Base64Url.encode(tv.publicKey), id, """{"v":1}""")
        val envelope = (sealed as EnvelopeResult.Ok).value
        assertEquals("""{"v":1}""", (PairingEnvelope.open(crypto, tv, id, envelope) as EnvelopeResult.Ok).value)
        assertTrue(PairingEnvelope.open(crypto, crypto.generateKeyPair(), id, envelope) is EnvelopeResult.Refused, "another key refuses")
    }

    @Test
    fun aPointOffTheCurveIsRefusedNotThrown() {
        val own = crypto.generateKeyPair()
        val bad = own.publicKey.copyOf().also { it[64] = (it[64] + 1).toByte() }
        assertNull(crypto.agree(own, bad))
        assertNull(crypto.agree(own, ByteArray(10)))
    }
}
