package com.nuvio.app.core.build

actual object AppFeaturePolicy {
    actual val pluginsEnabled: Boolean = false
    actual val downloadsEnabled: Boolean = true
    actual val notificationsEnabled: Boolean = true
    // Store builds hide the addon system: pure BYO-IPTV player posture.
    actual val addonsEnabled: Boolean = false
    // Debrid is a torrent-cache service: same store posture as addons and P2P (Apple 5.2.3).
    actual val debridEnabled: Boolean = false
    // Add-ons stay for discovery (catalogs, metadata, subtitles), never as stream sources. The one deliberate exception
    // is add-on trailers, which play in the app (owner decision 2026-12-10, see trailerPlaybackMode); add-on stream
    // sources, P2P, Usenet and debrid stay off.
    actual val addonStreamSourcesEnabled: Boolean = false
    actual val supportersContributorsPageEnabled: Boolean = false
    actual val donationActionsEnabled: Boolean = false
    actual val donationProgressEnabled: Boolean = true
    actual val accountDeletionEnabled: Boolean = true
    actual val personalMediaAddonCopyEnabled: Boolean = true
    actual val p2pEnabled: Boolean = false
    actual val externalPlayerSupported: Boolean = true
    actual val usenetEnabled: Boolean = false
    actual val trailerPlaybackMode: TrailerPlaybackMode = TrailerPlaybackMode.IN_APP
    actual val youTubeTrailerPlaybackEnabled: Boolean = false
    actual val heroTrailerPlaybackSupported: Boolean = false
    actual val inAppUpdaterEnabled: Boolean = false
    actual val imdbRatingLogoEnabled: Boolean = false
    actual val mediaPlaybackForegroundServiceEnabled: Boolean = false
    actual val debugBackendSwitcherEnabled: Boolean = AppBuildConfig.IS_DEBUG_BUILD
    actual val downloadForegroundServiceEnabled: Boolean = false
    /** Build flavor reported in analytics as `build_flavor`: "full" (sideload) or "store" (Play / App Store). */
    actual val buildFlavor: String = "store"
    actual val customServerConnectionsEnabled: Boolean = false
}
