package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.PlayerControlsState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** F4a on desktop: libmpv's audio-delay in seconds, and the native Audio panel's delay row state. */
class MpvAudioDelayTest {

    @Test
    fun delayIsSecondsWithADotWhateverTheLocale() {
        assertEquals("0.000", mpvAudioDelaySeconds(0))
        assertEquals("0.250", mpvAudioDelaySeconds(250))
        assertEquals("-1.050", mpvAudioDelaySeconds(-1050))
        assertEquals("5.000", mpvAudioDelaySeconds(5000))
    }

    @Test
    fun audioDelayRowAndSpeedGateReachTheBar() {
        val json = PlayerControlsState(
            title = "BBC One",
            isLive = true,
            speedAvailable = false,
            audioDelayAvailable = true,
            audioDelayMs = 400,
        ).toControlsJson(isFullscreen = false)
        assertTrue("\"speedAvailable\":false" in json, json)
        assertTrue("\"audioDelayAvailable\":true" in json, json)
        assertTrue("\"audioDelayMs\":400" in json, json)
    }

    @Test
    fun vodKeepsItsSpeedButtonByDefault() {
        val json = PlayerControlsState(title = "Film").toControlsJson(isFullscreen = false)
        assertTrue("\"speedAvailable\":true" in json, json)
    }
}
