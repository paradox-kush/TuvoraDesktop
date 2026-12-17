package com.nuvio.app

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LaunchIntroPolicyTest {
    @Test
    fun nuvioSplashAnimationNeverPlaysInTuvora() {
        assertFalse(
            LaunchIntroPolicy.shouldPlay(ownsAppRuntime = true, wordmarkMatchesLaunchIcon = true, animationsEnabled = true),
            "upstream's splash is a Nuvio logo animation and must stay off until Tuvora artwork ships",
        )
    }

    @Test
    fun aTuvoraAnimationWouldFollowUpstreamConditions() {
        assertTrue(LaunchIntroPolicy.shouldPlay(true, true, true, brandAnimationAvailable = true))
        assertFalse(LaunchIntroPolicy.shouldPlay(false, true, true, brandAnimationAvailable = true))
        assertFalse(LaunchIntroPolicy.shouldPlay(true, false, true, brandAnimationAvailable = true))
        assertFalse(LaunchIntroPolicy.shouldPlay(true, true, false, brandAnimationAvailable = true))
    }
}
