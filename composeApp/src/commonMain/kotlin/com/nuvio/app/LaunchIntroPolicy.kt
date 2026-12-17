package com.nuvio.app

/**
 * Fork guard for upstream's animated splash (a44d11fc6 / fb0254c8f): the Lottie files and the
 * `launch_symbol` fallback are Nuvio's logo animation, so the intro must never play in Tuvora until a
 * Tuvora animation ships. The launch screen then shows the pinned Tuvora wordmark exactly as before.
 */
internal object LaunchIntroPolicy {
    /** Flip only when `files/splash*.json` and `launch_symbol` carry Tuvora artwork. */
    const val TUVORA_ANIMATION_AVAILABLE: Boolean = false

    fun shouldPlay(
        ownsAppRuntime: Boolean,
        wordmarkMatchesLaunchIcon: Boolean,
        animationsEnabled: Boolean,
        brandAnimationAvailable: Boolean = TUVORA_ANIMATION_AVAILABLE,
    ): Boolean = brandAnimationAvailable && ownsAppRuntime && wordmarkMatchesLaunchIcon && animationsEnabled
}
