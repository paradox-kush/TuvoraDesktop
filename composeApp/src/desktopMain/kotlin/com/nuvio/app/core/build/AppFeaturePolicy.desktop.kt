package com.nuvio.app.core.build

private val isWindowsDesktop = System.getProperty("os.name")
    ?.startsWith("Windows", ignoreCase = true)
    ?: false

actual object AppFeaturePolicy {
    actual val pluginsEnabled: Boolean = true
    actual val downloadsEnabled: Boolean = true
    actual val notificationsEnabled: Boolean = false
    // Desktop is a sideload distribution — full addon system stays on.
    actual val addonsEnabled: Boolean = true
    actual val debridEnabled: Boolean = true
    actual val addonStreamSourcesEnabled: Boolean = true
    actual val supportersContributorsPageEnabled: Boolean = false
    // Upstream custom-server + donation flags the fork does not use (fork = SyncBackend + its own
    // Donate row via DONATIONS_DONATE_URL); kept off.
    actual val donationActionsEnabled: Boolean = false
    actual val donationProgressEnabled: Boolean = false
    actual val accountDeletionEnabled: Boolean = false
    actual val personalMediaAddonCopyEnabled: Boolean = false
    actual val p2pEnabled: Boolean = true
    actual val usenetEnabled: Boolean = false
    actual val externalPlayerSupported: Boolean = false
    actual val trailerPlaybackMode: TrailerPlaybackMode = TrailerPlaybackMode.IN_APP
    actual val youTubeTrailerPlaybackEnabled: Boolean = true
    actual val heroTrailerPlaybackSupported: Boolean = true
    actual val inAppUpdaterEnabled: Boolean = true
    actual val imdbRatingLogoEnabled: Boolean = true
    actual val mediaPlaybackForegroundServiceEnabled: Boolean = false
    actual val debugBackendSwitcherEnabled: Boolean = AppBuildConfig.IS_DEBUG_BUILD
    actual val downloadForegroundServiceEnabled: Boolean = false
    /** Build flavor reported in analytics as `build_flavor`: "full" (sideload) or "store" (Play / App Store). */
    actual val buildFlavor: String = "full"
    actual val customServerConnectionsEnabled: Boolean = false
}
