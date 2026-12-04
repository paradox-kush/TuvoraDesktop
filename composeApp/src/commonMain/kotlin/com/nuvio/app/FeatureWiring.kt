package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.nuvio.app.features.common.lifecycle.FeatureRegistry
import com.nuvio.app.features.common.lifecycle.LocalRevertFailureSink
import com.nuvio.app.features.common.lifecycle.logRevertFailure
import com.nuvio.app.core.contracts.LocalIptvCatalog
import com.nuvio.app.features.iptv.XtreamRepository
import com.nuvio.app.core.contracts.HomeRecAccess
import com.nuvio.app.core.rec.HomeRecBinderImpl
import com.nuvio.app.core.contracts.IptvSettingsSectionAccess
import com.nuvio.app.features.iptv.IptvSettingsSectionImpl
import com.nuvio.app.core.contracts.HomeSportsSectionAccess
import com.nuvio.app.features.radar.RadarHomeSportsSection
import com.nuvio.app.core.contracts.IptvHubContentAccess
import com.nuvio.app.core.contracts.SetupCodeEntryAccess
import com.nuvio.app.features.iptv.SetupCodeEntryImpl
import com.nuvio.app.features.iptv.XtreamHubContent
import com.nuvio.app.core.contracts.SportsHubContentAccess
import com.nuvio.app.features.radar.RadarHubContent
import com.nuvio.app.core.contracts.LiveTvContentAccess
import com.nuvio.app.features.livetv.LiveTvContentImpl
import com.nuvio.app.core.contracts.HomeAnnouncementsSectionAccess
import com.nuvio.app.features.announcements.api.AnnouncementsFeature
import com.nuvio.app.features.recordings.api.LocalRecordings
import com.nuvio.app.features.recordings.api.LocalRecordingsFolder
import com.nuvio.app.features.recordings.api.RecordingsFolderAccess
import com.nuvio.app.features.recordings.api.RecordingsAccess
import com.nuvio.app.features.recordings.api.installPlatformRecordings
import com.nuvio.app.features.recordings.api.startPlatformRecordings
import com.nuvio.app.core.contracts.CalendarScreenContentAccess
import com.nuvio.app.core.contracts.DetailsCalendarBellAccess
import com.nuvio.app.core.contracts.HomeCalendarSectionAccess
import com.nuvio.app.features.calendar.api.CalendarFeature
import com.nuvio.app.features.calendar.api.CalendarUiSlots
import com.nuvio.app.features.livetv.LiveNowWatching
import com.nuvio.app.features.radar.RadarGameWatch
import com.nuvio.app.features.sportsdetail.api.LocalGameWatch
import com.nuvio.app.features.sportsdetail.api.LocalSportsDetail
import com.nuvio.app.features.sportsdetail.api.SportsDetail
import com.nuvio.app.features.sportsdetail.api.SportsDetailAccess
import com.nuvio.app.core.contracts.SportsAlertsHostAccess
import com.nuvio.app.core.contracts.SportsAlertsSettingsSectionAccess
import com.nuvio.app.features.radar.alerts.SportsAlertBannerHostImpl
import com.nuvio.app.features.radar.alerts.SportsAlerts
import com.nuvio.app.features.radar.alerts.SportsAlertsSettingsSectionImpl

/**
 * THE one firewall exception (rules doc Rule 1 / R2b): the only non-fork file allowed to name fork
 * implementations, because KMP commonMain has no classpath auto-discovery (no ServiceLoader /
 * reflection) — something must statically reference the fork registrations, and this is that
 * something. It is the permanent, single allowlist entry in the architecture test, and is fork-only
 * in practice (absent upstream) so it carries zero merge cost.
 *
 * Two wiring points, deliberately separate:
 *   - [registerFeatureContributions] — PROCESS-INIT (contributions + ports registered once per
 *     process), called from the platform entry point.
 *   - [installFeatures] — COMPOSITION (provides the ports as CompositionLocals to the UI tree).
 *
 * Phase 0 status: no feature ports exist yet (S3a defines the first). This file lands as the
 * structure + the loud init guard, so the bootstrap is proven before any port is built on it. Each
 * later seam adds its registration/provision line here — do NOT invent ports to fill it.
 */


private val sportsDetailService by lazy { SportsDetail.createPersistent() }
private val gameWatch by lazy { RadarGameWatch(LiveNowWatching.channel) }

/**
 * Called ONCE per PROCESS from a genuinely once-per-process entry point:
 *   Android → `NuvioApplication.onCreate` (NOT `MainActivity.onCreate`, which re-runs on every
 *     configuration-change recreation in the same process → duplicate registration → crash on rotate);
 *   iOS → the app's `@main` bootstrap (NOT a view-controller factory — controllers recreate);
 *   Desktop → `main` before the window opens.
 * NEVER call from a @Composable body (recomposition re-runs it — same crash class).
 */
fun registerFeatureContributions() {
    registerLogicFeatureContributions()
    // UI slots: Compose content the fork contributes to shared screens (not compiled on Apple TV).
    HomeRecAccess.register(HomeRecBinderImpl)
    IptvSettingsSectionAccess.register(IptvSettingsSectionImpl)
    HomeSportsSectionAccess.register(RadarHomeSportsSection)
    IptvHubContentAccess.register(XtreamHubContent)
    SetupCodeEntryAccess.register(SetupCodeEntryImpl)
    SportsHubContentAccess.register(RadarHubContent)
    // The live player's Game control (S1b): which Sports game the channel is showing, and its page over the player.
    com.nuvio.app.core.contracts.LiveGamePanelAccess.register(com.nuvio.app.features.radar.RadarLiveGamePanel)
    LiveTvContentAccess.register(LiveTvContentImpl)
    com.nuvio.app.core.contracts.RecordingsContentAccess.register(com.nuvio.app.features.recordings.api.RecordingsContentImpl)
    // In-app announcements card on Home (lazy: the repository touches storage on first refresh).
    HomeAnnouncementsSectionAccess.register(AnnouncementsFeature.homeSection())
    // Recordings: the platform builds its repository once and publishes it (receivers and the service read it there).
    installPlatformRecordings()
    // Recording rules (series, repeating, keyword) are evaluated when the stored guide changes — an event, never a timer.
    // Process-lifetime: the Disposable is never disposed while the app runs. Only where this build can record at all.
    RecordingsAccess.current()?.let { port ->
        val caps = port.capabilities
        if (caps.canRecordLive || caps.canSaveCatchUp) {
            com.nuvio.app.features.recordings.api.RecordingRules.install(port, com.nuvio.app.features.livetv.LiveTvRecordingRuleGuide)
        }
    }
    // Calendar + reminders: the Home section (reminders card, opt-in Coming up row), the bell on details, the page.
    HomeCalendarSectionAccess.register(CalendarUiSlots.homeSection())
    DetailsCalendarBellAccess.register(CalendarUiSlots.detailsBell())
    // One per-show switch drives the OS episode alert and the Calendar bell: Notifications owns the switch, the Calendar
    // owns the bell (core/contracts/ShowAlerts.kt).
    // Desktop has no OS notification delivery yet (notificationsEnabled = false), so the switch is not offered at all: the
    // Calendar keeps its own bell and in-app New episodes card, with no "Alert me" chip that could only report a refusal.
    if (com.nuvio.app.core.build.AppFeaturePolicy.notificationsEnabled) {
        com.nuvio.app.core.contracts.ShowAlertSwitchAccess.register(com.nuvio.app.features.notifications.EpisodeReleaseNotificationsShowSwitch)
    }
    com.nuvio.app.core.contracts.ShowAlertBellMirrorAccess.register(CalendarFeature.alertBellMirror())
    CalendarScreenContentAccess.register(CalendarUiSlots.screen())
    // Game screen: registered at process init so every entry point finds the service, not only those wrapped in installFeatures.
    SportsDetailAccess.register(sportsDetailService, gameWatch)
    // In-app sports alerts: the banner over the app, its settings section, and the game screen's Watch port behind the
    // banner's "Watch". Desktop reads "during playback" as Never (SportsAlerts.platformSettings) and follows window presence.
    SportsAlerts.installWatch(gameWatch)
    SportsAlertsHostAccess.register(SportsAlertBannerHostImpl)
    SportsAlertsSettingsSectionAccess.register(SportsAlertsSettingsSectionImpl)
    // Tuvora Assistant (Desktop side panel; null where this repo does not ship it). App facts go in as plain ports.
    com.nuvio.app.features.assistant.api.createPlatformAssistant(
        activeProfile = AssistantWiring.activeProfile,
        refreshSurface = AssistantWiring::refreshSurface,
        session = AssistantWiring.session,
    )?.let { com.nuvio.app.core.contracts.AssistantPanelAccess.register(it) }
    FeatureRegistry.markInitialized()
}

/** Background work the features start once the process is up (after [registerFeatureContributions]); always off the main thread. */
fun startFeatureServices() {
    startPlatformRecordings()
}

/**
 * Wraps the app content, providing the fork ports to the UI tree. Provisioning ONLY — never
 * registration (that is process-init, above). The [check] makes a forgotten app-init call a loud
 * startup error instead of silently emptying every registry.
 */
@Composable
fun installFeatures(content: @Composable () -> Unit) {
    check(FeatureRegistry.isInitialized) {
        "registerFeatureContributions() was not called at app init — see FeatureWiring.kt"
    }
    CompositionLocalProvider(
        LocalRevertFailureSink provides ::logRevertFailure,
        LocalIptvCatalog provides XtreamRepository,   // S3a — stable object, safe in a static local
        LocalRecordings provides RecordingsAccess.current(),
        // Game screen: ONE service (persistent mapping storage) and the Watch block matcher + player-state port.
        LocalSportsDetail provides sportsDetailService,
        LocalGameWatch provides gameWatch,
        LocalRecordingsFolder provides RecordingsFolderAccess.current(),
        // Later seams add their ports here: LocalSportsData, LocalClock, …
    ) { content() }
}

/**
 * Previews and UI tests never run app-init, so they cannot use [installFeatures] (its [check] would
 * throw). This provides the ports as fakes and bypasses the guard. It lives in THIS file on purpose:
 * it names fork api types too, so any other home would need a second firewall exemption, eroding the
 * one-exception invariant. Phase 0 has no ports, so it currently only supplies the revert sink.
 */
@Composable
fun PreviewFeatureWiring(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalRevertFailureSink provides { /* no-op in previews */ },
    ) { content() }
}

/** The app-side facts Tuvora Assistant needs, adapted here so the feature names no foreign object. */
private object AssistantWiring {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    private fun current(): com.nuvio.app.features.assistant.api.AssistantProfile? =
        com.nuvio.app.features.profiles.ProfileRepository.state.value.activeProfile?.let {
            com.nuvio.app.features.assistant.api.AssistantProfile(it.profileIndex.toString(), it.name)
        }

    val activeProfile: kotlinx.coroutines.flow.StateFlow<com.nuvio.app.features.assistant.api.AssistantProfile?> by lazy {
        com.nuvio.app.features.profiles.ProfileRepository.state.map { current() }
            .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, current())
    }

    /** After an apply: pull the changed surface now (the realtime echo may lag), for the active profile. */
    fun refreshSurface(surface: String) {
        val profileId = com.nuvio.app.features.profiles.ProfileRepository.state.value.activeProfile?.profileIndex ?: return
        com.nuvio.app.core.sync.SyncManager.requestRealtimeSurfacePull(profileId, surface)
    }

    val session = object : com.nuvio.app.features.assistant.api.TuvoraSessionPort {
        override suspend fun accessToken(): String? = com.nuvio.app.core.auth.hostedAccessTokenOrNull()

        override suspend fun refresh(): Boolean = runCatching {
            com.nuvio.app.core.network.SupabaseProvider.client.auth.refreshCurrentSession()
            true
        }.getOrDefault(false)

        override fun webBaseUrl(): String = com.nuvio.app.features.iptv.ProviderSetupConfig.webBaseUrl
    }
}
