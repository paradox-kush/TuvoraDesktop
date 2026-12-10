package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioOnlyFallbackPolicyTest {
    private val clearKey = "cenc_decryption_key=00112233445566778899aabbccddeeff"

    @Test
    fun anAudioErrorWithoutClearKeyIsAnOrdinaryPlaybackError() {
        assertFalse(AudioOnlyFallbackPolicy.isAudioFailure(audioErrorReported = true, clearKeyOptions = ""))
        assertFalse(AudioOnlyFallbackPolicy.isAudioFailure(audioErrorReported = true, clearKeyOptions = null))
        assertFalse(
            AudioOnlyFallbackPolicy.offerPlayWithoutAudio(
                audioErrorReported = true, clearKeyOptions = "", singleUseLink = false, iptvSource = false,
            ),
        )
    }

    @Test
    fun aClearKeySourceWithAnAudioErrorOffersPlayWithoutAudio() {
        assertTrue(AudioOnlyFallbackPolicy.isAudioFailure(audioErrorReported = true, clearKeyOptions = clearKey))
        assertTrue(
            AudioOnlyFallbackPolicy.offerPlayWithoutAudio(
                audioErrorReported = true, clearKeyOptions = clearKey, singleUseLink = false, iptvSource = false,
            ),
        )
    }

    @Test
    fun noAudioErrorMeansNoAudioFailure() {
        assertFalse(AudioOnlyFallbackPolicy.isAudioFailure(audioErrorReported = false, clearKeyOptions = clearKey))
    }

    @Test
    fun neverOfferedForASingleUseLinkOrAnIptvSource() {
        assertFalse(
            AudioOnlyFallbackPolicy.offerPlayWithoutAudio(
                audioErrorReported = true, clearKeyOptions = clearKey, singleUseLink = true, iptvSource = false,
            ),
            "a re-open would spend a single-use link",
        )
        assertFalse(
            AudioOnlyFallbackPolicy.offerPlayWithoutAudio(
                audioErrorReported = true, clearKeyOptions = clearKey, singleUseLink = false, iptvSource = true,
            ),
            "never for an IPTV source",
        )
    }
}
