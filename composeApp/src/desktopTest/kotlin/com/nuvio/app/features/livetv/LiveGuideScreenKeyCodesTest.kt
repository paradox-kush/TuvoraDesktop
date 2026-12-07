package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The desktop controls page forwards guide keys as screenKey codes (player-ui/controls.js
 * `screenKeyForEvent`); LiveGuideKeys.onScreenKey reads them. A drift would move the cursor the wrong way.
 */
class LiveGuideScreenKeyCodesTest {
    private val js = assertNotNull(javaClass.classLoader.getResource("player-ui/controls.js")).readText()

    @Test
    fun `the page's key codes match LiveGuideKeys`() {
        mapOf(
            "ArrowUp" to LiveGuideKeys.SCREEN_KEY_UP,
            "ArrowDown" to LiveGuideKeys.SCREEN_KEY_DOWN,
            "ArrowLeft" to LiveGuideKeys.SCREEN_KEY_LEFT,
            "ArrowRight" to LiveGuideKeys.SCREEN_KEY_RIGHT,
        ).forEach { (code, value) ->
            assertTrue("case \"$code\": return event.shiftKey ? 0 : $value;" in js, "$code must map to $value")
        }
        assertTrue("const SCREEN_KEY_ENTER = ${LiveGuideKeys.SCREEN_KEY_ENTER};" in js)
        assertTrue("case \"ContextMenu\": return ${LiveGuideKeys.SCREEN_KEY_MENU};" in js)
    }
}
