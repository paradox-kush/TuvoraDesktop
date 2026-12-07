package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.LiveScreenKeyRoute.Target
import kotlin.test.Test
import kotlin.test.assertEquals

/** Desktop: keys from the player's controls page go to the guide, or to the menu open over it. */
class LiveScreenKeyRouteTest {

    @Test
    fun `with nothing open every key goes to the guide`() {
        listOf(1, 2, 3, 4, 5, 6).forEach { code ->
            assertEquals(Target.Guide(code), LiveScreenKeyRoute.route(code, sheetOpen = false), "code $code")
        }
    }

    @Test
    fun `an open menu takes the arrows and Enter`() {
        assertEquals(Target.SheetMove(GuideKeyNav.Key.UP), LiveScreenKeyRoute.route(LiveGuideKeys.SCREEN_KEY_UP, sheetOpen = true))
        assertEquals(Target.SheetMove(GuideKeyNav.Key.DOWN), LiveScreenKeyRoute.route(LiveGuideKeys.SCREEN_KEY_DOWN, sheetOpen = true))
        assertEquals(Target.SheetPress, LiveScreenKeyRoute.route(LiveGuideKeys.SCREEN_KEY_ENTER, sheetOpen = true))
    }

    @Test
    fun `the menu key over an open menu does nothing and never reaches the guide`() {
        assertEquals(Target.Ignore, LiveScreenKeyRoute.route(LiveGuideKeys.SCREEN_KEY_MENU, sheetOpen = true))
        assertEquals(Target.Ignore, LiveScreenKeyRoute.route(0, sheetOpen = true))
    }
}
