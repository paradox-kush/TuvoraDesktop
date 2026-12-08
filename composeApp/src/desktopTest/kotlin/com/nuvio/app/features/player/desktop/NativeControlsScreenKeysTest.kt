package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.PlayerControlsState
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The desktop controls page holds the keyboard while the player is on screen, docked Live TV
 * included, so the Compose guide under it never saw a key: the arrows seeked and changed volume.
 * With arrowKeysToScreen the page forwards the arrows, Enter and the menu key as screenKey events.
 */
class NativeControlsScreenKeysTest {
    private val js = assertNotNull(javaClass.classLoader.getResource("player-ui/controls.js")).readText()

    @Test
    fun `the flag reaches the native controls`() {
        val json = PlayerControlsState(arrowKeysToScreen = true).toControlsJson(isFullscreen = false)
        assertTrue("\"arrowKeysToScreen\":true" in json, json)
    }

    @Test
    fun `the page forwards keys to the screen before seek and volume when asked`() {
        val forward = js.indexOf("if (state.arrowKeysToScreen && !activeModal)")
        val seekVolume = js.indexOf("const command = shortcutCommandForEvent(event);")
        assertTrue(forward > 0, "controls.js must gate the forwarding on state.arrowKeysToScreen")
        assertTrue(forward < seekVolume, "forwarding must run before the arrows become seek / volume")
        assertTrue("send(\"screenKey\", screenKey)" in js.substring(forward, seekVolume))
    }
}
