package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.features.streams.StreamBadge

interface PlayerEngineController {
    val playbackEngine: AndroidPlaybackEngine? get() = null
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun trySeekTo(positionMs: Long): Boolean {
        seekTo(positionMs)
        return true
    }
    fun seekBy(offsetMs: Long)
    fun retry()
    /**
     * Reopen the current source at 0:00 on THIS player ("Start from beginning"). A new player would
     * first wait for the old one to tear down, and with a slow provider the old one is stuck in the
     * very read the viewer is trying to escape. Engines that cannot seek before playback starts
     * (mpv) override this to reload with a start position.
     */
    fun restartFromBeginning() = seekTo(0L)

    /**
     * Reinitialise the video pipeline, leaving the connection alone — for a live channel whose
     * picture died while its audio kept arriving. Returns false when the engine has no such
     * primitive, so the caller escalates to a full re-resolve instead of spending a recovery
     * attempt on nothing.
     *
     * Deliberately not [retry]: a live link carries an expiring, sometimes single-use token, and
     * providers cap concurrent connections. Re-resolving a stream that is still delivering audio
     * can cost the viewer the half-working stream they still had.
     */
    fun resetVideoPipeline(): Boolean = false
    /** Reloads the current stream with the audio track disabled (e.g. missing ClearKey audio key). */
    fun playWithoutAudio() {}
    fun setPlaybackSpeed(speed: Float)
    fun setMuted(muted: Boolean) {}
    /** Adjusts output volume by [deltaFraction] on a 0..1 scale; true when the platform applied it. */
    fun adjustVolumeBy(deltaFraction: Float): Boolean = false
    fun getAudioTracks(): List<AudioTrack>
    fun getSubtitleTracks(): List<SubtitleTrack>

    /**
     * Facts about the stream being decoded, for the stream info overlay. Defaulted so an
     * engine that cannot report them degrades to no overlay instead of failing to build.
     * Implementations must not throw — this is diagnostics, and it is called from the UI
     * thread when playback starts.
     */
    fun getStreamInfo(): PlayerStreamInfo = PlayerStreamInfo()

    /**
     * Stream facts for telemetry only. Defaults to [getStreamInfo]; an engine whose [getStreamInfo] makes
     * blocking native reads (Desktop mpv) overrides this to answer from cached facts, because telemetry is
     * built on the UI thread.
     */
    fun getTelemetryStreamInfo(): PlayerStreamInfo = getStreamInfo()
    fun applyAudioLanguagePreferences(languages: List<String>)
    fun selectAudioTrack(index: Int)
    fun selectSubtitleTrack(index: Int)
    fun setSubtitleUri(url: String)
    fun clearExternalSubtitle()
    fun clearExternalSubtitleAndSelect(trackIndex: Int)
    fun applySubtitleStyle(style: SubtitleStyleState, useLibass: Boolean = false) {}
    fun applySubtitlePreferences(
        preferredLanguage: String,
        secondaryPreferredLanguage: String? = null,
        useForcedSubtitles: Boolean,
        autoSelectionApplied: Boolean,
        hasActiveSubtitle: Boolean,
        useCustomSubtitles: Boolean = false,
    ) {}
    fun setSubtitleVisible(visible: Boolean) {}
    fun setSubtitleDelayMs(delayMs: Int) {}
    val supportsAssStyleCustomization: Boolean get() = false
    val rendersAssNatively: Boolean get() = false
    /** Whether [setAudioDelayMs] has an effect; the player hides the audio delay control otherwise. */
    val supportsAudioDelay: Boolean get() = false
    /** Plays the audio [delayMs] later than the video; negative values play it earlier. */
    fun setAudioDelayMs(delayMs: Int) {}
    /** Whether [setAudioAmplificationDb] has an effect; the player hides the amplification control otherwise. */
    val supportsAudioAmplification: Boolean get() = false
    /** Boosts the audio by [db] decibels, from 0 (off) to [AUDIO_AMPLIFICATION_MAX_DB]. */
    fun setAudioAmplificationDb(db: Int) {}
    /** Whether the audio playing now goes through a downmix whose center level [setCenterMixLevelDb] changes. */
    fun isCenterMixActive(): Boolean = false
    /** Center channel level in the downmix, from [CENTER_MIX_LEVEL_MIN_DB] to [CENTER_MIX_LEVEL_MAX_DB]. */
    fun setCenterMixLevelDb(db: Int) {}
    /** Whether [setNightMode] has an effect; the player hides the night mode control otherwise. */
    val supportsNightMode: Boolean get() = false
    /** Lifts dialogue and quiet sounds by the [mode]'s level; [NightMode.OFF] leaves the audio as mixed. */
    fun setNightMode(mode: NightMode) {}
    fun configureIosVideoOutput(settings: PlayerSettingsUiState) {}
    fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {}
    fun clearNowPlayingInfo() {}

    /** Optional barrier for platforms that must release native resources before their route is removed. */
    fun releaseBeforeNavigation(
        onReleased: () -> Unit,
        onReleaseFailed: (String) -> Unit = {},
    ) {
        onReleased()
    }

    suspend fun getMediaInfo(): PlayerMediaInfo = PlayerMediaInfo()
    /** The loaded file's chapters, unsorted; empty when the engine cannot read them. */
    suspend fun getChapters(): List<PlayerChapter> = emptyList()

    /**
     * True when this engine can hold a live stream's past in memory ([setLiveCacheBudget] +
     * [liveSeekWindow] do something). Default false: an engine without the hooks keeps the plain
     * pause it always had.
     */
    val supportsLiveBackBuffer: Boolean get() = false

    /**
     * Sizes the engine's own demuxer cache for a live stream: [maxBytes] ahead of the playhead,
     * [maxBackBytes] behind it, [cacheSecs] of read-ahead. A pause of N seconds needs the forward cache
     * (and its seconds limit) raised, a rewind needs the back buffer. Applies to the CURRENT stream.
     * Must be safe to call from the UI thread (engines queue it off-thread). Default: no-op.
     */
    fun setLiveCacheBudget(maxBytes: Long, maxBackBytes: Long, cacheSecs: Long) {}

    /**
     * What the engine can seek within right now on a live stream, or null when it cannot say. Must not
     * block (read an observed shadow, never ask the engine). Default: null.
     */
    fun liveSeekWindow(): LiveSeekWindow? = null
}

enum class PlayerControlsAction {
    ToggleChrome,
    RevealLockedOverlay,
    Back,
    ToggleFullscreen,
    TogglePlayback,
    KeyboardTogglePlayback,
    SeekBack,
    KeyboardSeekBack,
    SeekForward,
    KeyboardSeekForward,
    KeyboardVolumeDown,
    KeyboardVolumeUp,
    PictureInPicture,
    ResizeMode,
    Speed,
    Subtitles,
    Audio,
    Sources,
    Episodes,
    OpenExternalPlayer,
    SubmitIntro,
    LockToggle,
    VideoSettings,
    DoubleTapSeekBack,
    DoubleTapSeekForward,
    /** The native error panel's Retry (a failed VOD start or an exhausted live reconnect). */
    RetryPlayback,
    /** The native error panel's "Send report" (Telemetry v2). The panel shows the outcome in its own button label. */
    SendReport,
    /** The native error panel's "Play anyway without audio" (AudioOnlyFallbackPolicy; upstream 8246e4d6d). */
    PlayWithoutAudio,
}

data class PlayerControlSubtitleFont(
    val id: String,
    val label: String,
)

data class PlayerControlChapter(
    val startMs: Long,
    val title: String,
)

data class PlayerControlInfoItem(
    val label: String,
    val value: String,
)

data class PlayerControlInfoSection(
    val title: String,
    val logo: String? = null,
    val name: String? = null,
    val subtitle: String? = null,
    val description: String? = null,
    val items: List<PlayerControlInfoItem> = emptyList(),
)

data class PlayerControlsState(
    val title: String = "",
    val episodeText: String = "",
    val streamTitle: String = "",
    val providerName: String = "",
    val pauseOverlayEnabled: Boolean = true,
    val pauseOverlayWatchingLabel: String = "You're watching",
    val pauseOverlayLogo: String? = null,
    val pauseOverlayEpisodeInfo: String = "",
    val pauseOverlayEpisodeTitle: String = "",
    val pauseOverlayDescription: String = "",
    val resizeModeLabel: String = "Fit",
    val playbackSpeedLabel: String = "1x",
    val holdToSpeedEnabled: Boolean = true,
    val holdToSpeedValue: Float? = 2f,
    val volumeLevel: Float? = null,
    val subtitlesLabel: String = "Subs",
    val audioLabel: String = "Audio",
    val sourcesLabel: String = "Sources",
    val episodesLabel: String = "Episodes",
    val externalPlayerLabel: String = "External",
    val playLabel: String = "Play",
    val pauseLabel: String = "Pause",
    val closeLabel: String = "Close player",
    val mutedLabel: String = "",
    val muteLabel: String = "Mute",
    val unmuteLabel: String = "Unmute",
    val showRemainingTimeLabel: String = "Show remaining time",
    val showElapsedTimeLabel: String = "Show elapsed time",
    val volumeLevelLabelFormat: String = "",
    val lockLabel: String = "Lock player controls",
    val unlockLabel: String = "Unlock player controls",
    val submitIntroLabel: String = "Submit Intro",
    val videoSettingsLabel: String = "Video settings",
    val tapToUnlockLabel: String = "Tap to unlock",
    val pipLabel: String = "",
    val pipPlaceholderTitle: String = "",
    val pipRestoreLabel: String = "",
    val pipWindowTitle: String = "",
    val playbackErrorTitle: String = "Playback error",
    val playbackErrorMessage: String = "",
    val playbackErrorActionLabel: String = "Go back",
    /** Empty = the error panel offers no Retry. */
    val playbackErrorRetryLabel: String = "",
    /** Empty = no "Send report" in the error panel; after a press it carries the outcome text. */
    val playbackErrorReportLabel: String = "",
    /** Empty = the error panel offers no "Play anyway without audio" (AudioOnlyFallbackPolicy). */
    val playbackErrorPlayWithoutAudioLabel: String = "",
    val sourcesPanelTitle: String = "Sources",
    val episodesPanelTitle: String = "Episodes",
    val streamsPanelTitle: String = "Streams",
    val allFilterLabel: String = "All",
    val reloadLabel: String = "Reload",
    val backLabel: String = "Back",
    val panelCloseLabel: String = "Close",
    val cancelLabel: String = "Cancel",
    val playingLabel: String = "Playing",
    val noStreamsLabel: String = "No streams found",
    val noEpisodesLabel: String = "No episodes available",
    val submitIntroPanelTitle: String = "Submit Timestamps",
    val submitIntroSegmentTypeLabel: String = "SEGMENT TYPE",
    val submitIntroSegmentIntroLabel: String = "Intro",
    val submitIntroSegmentRecapLabel: String = "Recap",
    val submitIntroSegmentOutroLabel: String = "Outro",
    val submitIntroStartTimeLabel: String = "START TIME (MM:SS)",
    val submitIntroEndTimeLabel: String = "END TIME (MM:SS)",
    val submitIntroCaptureLabel: String = "Capture",
    val submitIntroSubmitLabel: String = "Submit",
    val p2pConsentTitle: String = "P2P Streaming",
    val p2pConsentBody: String = "",
    val p2pConsentEnableLabel: String = "Enable P2P",
    val p2pConsentCancelLabel: String = "Cancel",
    val speedPanelTitle: String = "Playback Speed",
    val audioTracksPanelTitle: String = "Audio Tracks",
    val noAudioTracksLabel: String = "No audio tracks available",
    val subtitlesPanelTitle: String = "Subtitles",
    val subtitleLanguagesLabel: String = "Languages",
    val subtitleBuiltInTabLabel: String = "Built-in",
    val subtitleAddonsTabLabel: String = "Addons",
    val subtitleStyleTabLabel: String = "Style",
    val customSubtitleStyleLabel: String = "Customize ASS/SSA styling",
    val forcedLabel: String = "Forced",
    val noneLabel: String = "None",
    val noSubtitlesLabel: String = "No subtitles found",
    val subtitleDelayLabel: String = "Subtitle Delay",
    val resetLabel: String = "Reset",
    val autoSyncLabel: String = "Auto Sync",
    val reloadSmallLabel: String = "Reload",
    val captureLineLabel: String = "Capture",
    val selectAddonSubtitleFirstLabel: String = "Select an addon subtitle first",
    val loadingSubtitleLinesLabel: String = "Loading subtitle lines...",
    val fontSizeLabel: String = "Font Size",
    val outlineLabel: String = "Outline",
    val boldLabel: String = "Bold",
    val bottomOffsetLabel: String = "Bottom Offset",
    val sidePaddingLabel: String = "Side padding",
    val colorLabel: String = "Color",
    val textOpacityLabel: String = "Text Opacity",
    val outlineColorLabel: String = "Outline Color",
    val fontLabel: String = "Font",
    val backgroundColorLabel: String = "Background Color",
    val backgroundOpacityLabel: String = "Background opacity",
    val fontImportLabel: String = "Import font",
    val fontImportHint: String = "",
    val fontImportError: String = "",
    val doneLabel: String = "Done",
    val fontRemoveLabel: String = "Remove {name}",
    val subtitleFontImportFailed: Boolean = false,
    val shadowLabel: String = "Drop shadow",
    val shadowOpacityLabel: String = "Shadow opacity",
    val shadowSizeLabel: String = "Shadow size",
    val subtitleFonts: List<PlayerControlSubtitleFont> = emptyList(),
    val noSubtitleLinesFoundLabel: String = "No subtitle lines found",
    val resetDefaultsLabel: String = "Reset Defaults",
    val onLabel: String = "On",
    val offLabel: String = "Off",
    val themeAccentColor: String = "#2f6fed",
    val themeAccentGradientColors: List<String> = emptyList(),
    val themeAccentStrongColor: String = "#3c7bff",
    val themeOnAccentColor: String = "#ffffff",
    val themeFocusColor: String = "#9ecaff",
    val themeSelectedSurfaceColor: String = "#26384f",
    val themeSelectedSurfaceHoverColor: String = "#2d4565",
    val themeSelectedRingColor: String = "rgba(47, 111, 237, .35)",
    val themeTimelineFillColor: String = "#ffffff",
    val themeTimelineTrackColor: String = "rgba(255, 255, 255, .3)",
    val themeBufferingColor: String = "#ffffff",
    val themeBufferingTrackColor: String = "rgba(255, 255, 255, .35)",
    val themeControlForegroundColor: String = "#ffffff",
    val themeSurfaceElevatedColor: String = "#16171d",
    val themeSurfaceCardColor: String = "rgba(255, 255, 255, .08)",
    val themeSurfacePopoverColor: String = "rgba(255, 255, 255, .08)",
    val themeTextPrimaryColor: String = "#ffffff",
    val themeTextSecondaryColor: String = "rgba(255, 255, 255, .72)",
    val themeTextMutedColor: String = "rgba(255, 255, 255, .60)",
    val themeBorderDefaultColor: String = "rgba(255, 255, 255, .12)",
    val themeDangerColor: String = "#e5484d",
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val isLocked: Boolean = false,
    val lockedOverlayVisible: Boolean = false,
    val controlsVisible: Boolean = true,
    val parentalWarnings: List<ParentalWarning> = emptyList(),
    val showParentalGuide: Boolean = false,
    /** Bumped when the runtime refuses a native play/pause request: the controls drop their optimistic state. */
    val playbackResyncToken: Long = 0L,
    val showOpeningOverlay: Boolean = false,
    val openingArtwork: String? = null,
    val openingLogo: String? = null,
    val openingTitle: String = "",
    val openingMessage: String? = null,
    val openingProgress: Float? = null,
    val skipPromptVisible: Boolean = false,
    val skipPromptLabel: String = "Skip",
    val skipPromptStartMs: Long = 0L,
    val skipPromptEndMs: Long = 0L,
    val skipPromptDismissed: Boolean = false,
    val nextEpisodeVisible: Boolean = false,
    val nextEpisodeHeaderLabel: String = "Next episode",
    val nextEpisodeTitle: String = "",
    val nextEpisodeThumbnail: String = "",
    val nextEpisodeThumbnailBlurred: Boolean = false,
    val nextEpisodeStatus: String = "",
    val nextEpisodeActionLabel: String = "Play",
    val nextEpisodePlayable: Boolean = false,
    val nextEpisodeExitLabel: String = "",
    val showSubmitIntro: Boolean = false,
    val showVideoSettings: Boolean = false,
    val showSources: Boolean = false,
    val showEpisodes: Boolean = false,
    val showExternalPlayer: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    /** P1: a live channel (not a replay) — the native bar shows LIVE instead of a seek bar and times. */
    val isLive: Boolean = false,
    /**
     * Live pause / rewind: the live stream is time-shifted inside [liveRewindStartMs]..[liveRewindEndMs] (the engine's
     * own clock), so the native bar spans that window and the time label becomes the "-mm:ss - LIVE" chip.
     */
    val liveRewindActive: Boolean = false,
    val liveRewindStartMs: Long = 0L,
    val liveRewindEndMs: Long = 0L,
    /** F58: false hides the native Speed button (the live edge — LivePlaybackSpeedPolicy). */
    val speedAvailable: Boolean = true,
    /**
     * The hosting screen owns the arrows, Enter and the menu key (Live TV's docked guide). The desktop
     * controls page holds the keyboard, so it forwards them as `screenKey` events instead of seeking.
     */
    val arrowKeysToScreen: Boolean = false,
    /** F4a: the engine can shift audio; the native Audio panel then shows its Audio Delay row. */
    val audioDelayAvailable: Boolean = false,
    val audioDelayMs: Int = 0,
    val audioDelayLabel: String = "Audio Delay",
    val bufferedPositionMs: Long = 0L,
    val sourceIsLoading: Boolean = false,
    val sourceFilters: List<PlayerControlFilterItem> = emptyList(),
    val sourceItems: List<PlayerControlSourceItem> = emptyList(),
    val episodeItems: List<PlayerControlEpisodeItem> = emptyList(),
    val episodeSeasons: List<PlayerControlSeasonItem> = emptyList(),
    val episodeStreamsVisible: Boolean = false,
    val episodeStreamsIsLoading: Boolean = false,
    val selectedEpisodeLabel: String = "",
    val episodeStreamFilters: List<PlayerControlFilterItem> = emptyList(),
    val episodeStreamItems: List<PlayerControlSourceItem> = emptyList(),
    val blurUnwatchedEpisodes: Boolean = false,
    val submitIntroSegmentType: String = "intro",
    val submitIntroStartTime: String = "00:00",
    val submitIntroEndTime: String = "00:00",
    val isSubmitIntroSubmitting: Boolean = false,
    val submitIntroStatusMessage: String = "",
    val showP2pConsent: Boolean = false,
    val subtitleActiveTab: String = "BuiltIn",
    val subtitleLanguageItems: List<PlayerControlSubtitleLanguageItem> = emptyList(),
    val subtitleOptionItems: List<PlayerControlSubtitleOptionItem> = emptyList(),
    val selectedSubtitleLanguageKey: String = "__off__",
    val selectedSubtitleOptionId: String = "",
    val addonSubtitleItems: List<PlayerControlAddonSubtitleItem> = emptyList(),
    val isLoadingAddonSubtitles: Boolean = false,
    val selectedAddonSubtitleId: String = "",
    val useCustomSubtitles: Boolean = false,
    val showCustomSubtitleStyleToggle: Boolean = false,
    val customSubtitleStylingEnabled: Boolean = false,
    val subtitleStyle: SubtitleStyleState = SubtitleStyleState.DEFAULT,
    val subtitleDelayMs: Int = 0,
    val hasSelectedAddonSubtitle: Boolean = false,
    val subtitleAutoSyncCapturedPositionMs: Long = -1L,
    val subtitleAutoSyncCues: List<PlayerControlSubtitleCueItem> = emptyList(),
    val subtitleAutoSyncIsLoading: Boolean = false,
    val subtitleAutoSyncErrorMessage: String = "",
    val closeModalsToken: Long = 0L,
    val submitIntroContentKey: String = "",
    val submitIntroSuccessToken: Long = 0L,
    val notificationMessage: String = "",
    val notificationToken: Long = 0L,
    val party: PlayerControlPartyState = PlayerControlPartyState(),
    val badges: List<StreamBadge> = emptyList(),
    val chapters: List<PlayerControlChapter> = emptyList(),
    val chapterTitleEnabled: Boolean = true,
    val chaptersLabel: String = "Chapters",
    val chaptersPanelTitle: String = "Chapters",
    val chapterRemainingTemplate: String = "{time} left",
    val autoSyncedLabel: String = "Auto synced",
    val subtitleSyncState: String = "",
    val subtitleSyncStateLabel: String = "",
    val subtitleSyncStatusTitle: String = "Auto sync status",
    val streamInfoLabel: String = "Stream info",
    val streamInfoSections: List<PlayerControlInfoSection> = emptyList(),
)

data class PlayerControlFilterItem(
    val id: String = "",
    val label: String = "",
    val isSelected: Boolean = false,
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
)

data class PlayerControlSeasonItem(
    val season: Int = 0,
    val label: String = "",
    val isSelected: Boolean = false,
)

data class PlayerControlSourceBadgeItem(
    val name: String = "",
    val imageURL: String = "",
    val tagColor: String = "",
    val tagStyle: String = "",
    val borderColor: String = "",
)

data class PlayerControlSourceItem(
    val index: Int = 0,
    val filterId: String = "",
    val label: String = "",
    val subtitle: String = "",
    val addonName: String = "",
    val addonLogo: String = "",
    val showAddonLogo: Boolean = false,
    val isCurrent: Boolean = false,
    val isEnabled: Boolean = true,
    val badges: List<PlayerControlSourceBadgeItem> = emptyList(),
    val formattedSize: String = "",
    val badgePlacement: String = "BOTTOM",
)

data class PlayerControlEpisodeItem(
    val index: Int = 0,
    val id: String = "",
    val title: String = "",
    val code: String = "",
    val overview: String = "",
    val thumbnail: String = "",
    val released: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val isCurrent: Boolean = false,
    val isWatched: Boolean = false,
)

data class PlayerControlAddonSubtitleItem(
    val index: Int = 0,
    val id: String = "",
    val display: String = "",
    val language: String = "",
    val languageLabel: String = "",
    val addonName: String = "",
    val isSelected: Boolean = false,
)

data class PlayerControlSubtitleLanguageItem(
    val key: String = "",
    val label: String = "",
    val count: Int = 0,
    val isSelected: Boolean = false,
)

data class PlayerControlSubtitleOptionItem(
    val id: String = "",
    val languageKey: String = "",
    val kind: String = "",
    val index: Int = 0,
    val sourceLabel: String = "",
    val title: String = "",
    val metadata: String = "",
    val formatBadge: String = "",
    val isSelected: Boolean = false,
    val isAutoSynced: Boolean = false,
)

data class PlayerControlSubtitleCueItem(
    val index: Int = 0,
    val timeMs: Long = 0L,
    val timeLabel: String = "",
    val text: String = "",
)

internal fun sanitizePlaybackHeaders(headers: Map<String, String>?): Map<String, String> {
    val rawHeaders = headers ?: return emptyMap()
    if (rawHeaders.isEmpty()) return emptyMap()

    val sanitized = LinkedHashMap<String, String>(rawHeaders.size)
    rawHeaders.forEach { (rawKey, rawValue) ->
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return@forEach
        if (key.equals("Range", ignoreCase = true)) return@forEach
        sanitized[key] = value
    }
    return sanitized
}

internal fun sanitizePlaybackResponseHeaders(headers: Map<String, String>?): Map<String, String> {
    val rawHeaders = headers ?: return emptyMap()
    if (rawHeaders.isEmpty()) return emptyMap()

    val sanitized = LinkedHashMap<String, String>(rawHeaders.size)
    rawHeaders.forEach { (rawKey, rawValue) ->
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return@forEach
        sanitized[key] = value
    }
    return sanitized
}

@Composable
expect fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String? = null,
    sourceHeaders: Map<String, String> = emptyMap(),
    /**
     * B259: credentials bound to the stream's origin (a Stalker portal's Cookie, Bearer token, Referer/Origin). Sent
     * ONLY by an engine that re-checks every redirect hop and drops them on one that leaves the host or downgrades
     * (Android Media3 in NuvioMobile). libmpv/FFmpeg re-sends custom headers on every redirect to any host, so every
     * libmpv lane, including every desktop bridge, ignores this; [sourceHeaders] is what they get. Never log.
     */
    originBoundHeaders: Map<String, String> = emptyMap(),
    sourceResponseHeaders: Map<String, String> = emptyMap(),
    // ClearKey DRM pairs (`kid:key,kid:key`, hex) of the stream, or null.
    clearKeys: String? = null,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle> = emptyList(),
    streamType: String? = null,
    /**
     * This source is a CATCH-UP recording arriving down the live pipe.
     *
     * Carried BESIDE [streamType] rather than replacing it: the archive is still delivered as a
     * live stream and the engine selection depends on that, so a new content type would ripple
     * through every comparison in the app while fixing nothing. Live-only behaviour reads
     * `live && !isCatchUpPlayback` — see CatchUpPlayback.
     */
    isCatchUpPlayback: Boolean = false,
    /**
     * The URL is spent after its first open (a live Stalker `create_link`). The engine then makes no
     * re-open of its own after a drop (mpv `stream-lavf-o reconnect=0`), and the app-level recovery
     * mints a fresh link. See [LiveLinkReconnectPolicy].
     */
    singleUseLink: Boolean = false,
    /**
     * Subtitle AutoSync may read this source's URL itself (HTTP Range requests for the container's
     * subtitle index): [com.nuvio.app.features.autosync.AutoSyncSourcePolicy.mayProbe] for the playing
     * item. False (the default) attaches add-on subtitles unchanged and never touches the URL, so an
     * own-source, live or catch-up link is never spent by a side request.
     */
    autoSyncMayProbeSource: Boolean = false,
    useYoutubeChunkedPlayback: Boolean = false,
    modifier: Modifier = Modifier,
    playWhenReady: Boolean = true,
    initialPositionMs: Long? = null,
    initialProgressFraction: Float? = null,
    initialPositionRequestKey: String? = null,
    /**
     * The source is a LOCAL growing HLS playlist (live pause buffer): prepare paused and park at the START
     * of its window, instead of joining the live edge as a live source normally does. Engines that cannot
     * honour it may ignore it (the screen then starts at the engine's own default).
     */
    startAtLiveWindowStart: Boolean = false,
    resizeMode: PlayerResizeMode = PlayerResizeMode.Fit,
    /** F36 manual zoom on top of [resizeMode] — see [VideoZoomPolicy] for how each engine applies it. */
    videoZoom: VideoZoom = VideoZoom.IDENTITY,
    playbackEngine: AndroidPlaybackEngine? = null,
    useNativeController: Boolean = false,
    playerControlsState: PlayerControlsState = PlayerControlsState(),
    onPlayerControlsAction: (PlayerControlsAction) -> Boolean = { false },
    onPlayerControlsEvent: (String, Double) -> Boolean = { _, _ -> false },
    onPlayerControlsScrubChange: (Long) -> Boolean = { false },
    onPlayerControlsScrubFinished: (Long) -> Boolean = { false },
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit = { _, _ -> },
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
    sourceAvailable: Boolean = true,
)
