package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.nuvio.app.core.analytics.Breadcrumbs
import com.nuvio.app.core.analytics.LivePlaybackFreezeReporter
import com.nuvio.app.core.analytics.LivePlaybackReconnector
import androidx.compose.ui.layout.onSizeChanged
import co.touchlab.kermit.Logger
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.AppPresenceState
import com.nuvio.app.core.ui.PresenceSnapshot
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.themePalette
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.numberedEpisodesInViewingOrder
import com.nuvio.app.features.p2p.P2pSettingsRepository
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.p2p.P2pStreamingState
import com.nuvio.app.features.p2p.TorrentStartWatch
import com.nuvio.app.features.p2p.TorrentErrorRecoveryPolicy
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.p2p.formatP2pMegabytes
import com.nuvio.app.features.p2p.formatP2pSpeed
import com.nuvio.app.features.player.skip.SkipIntroRepository
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.isSelectableForPlayback
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.autosync.AutoSyncState
import com.nuvio.app.features.autosync.AutoSyncSyncedSubtitle
import com.nuvio.app.isDesktop
import com.nuvio.app.features.player.skip.internalSkipAction
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.streams.ExternalPlayerAvailability
import com.nuvio.app.features.streams.streamAddonInstanceId
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.isIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.app.core.telemetry.api.FallbackTrigger
import com.nuvio.app.core.telemetry.api.PlaybackEngine
import com.nuvio.app.core.telemetry.api.PlaybackKind
import com.nuvio.app.core.telemetry.api.PlaybackSignal
import com.nuvio.app.core.telemetry.api.ReportCategory
import com.nuvio.app.core.telemetry.api.ReportContext
import com.nuvio.app.core.telemetry.api.ReportResult
import com.nuvio.app.core.telemetry.api.ReportSurface
import com.nuvio.app.core.telemetry.api.TelemetryAccess
import com.nuvio.app.core.telemetry.ui.reportResultMessage
import nuvio.composeapp.generated.resources.report_send
import kotlin.time.TimeSource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val playerControlsLog = Logger.withTag("PlayerControls")

internal const val AUDIO_DRM_ERROR_PREFIX = "[audio-drm] "

@Composable
internal fun PlayerScreenRuntime.RenderPlayerRuntimeUi(
    partyPanelWidth: Dp,
    partyPanelInset: Dp,
    dockPartyPanel: Boolean,
) {
    val audioUnavailableHint = org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.compose_player_audio_unavailable_hint,
    )
    val runtime = this
    val systemBackRegistration = args.onSystemBackHandlerChanged
    DisposableEffect(runtime, systemBackRegistration) {
        systemBackRegistration { runtime.requestBack() }
        onDispose { systemBackRegistration(null) }
    }
    val isInPip = rememberIsInPictureInPicture()
    val displayedPositionMs = scrubbingPositionMs ?: playbackSnapshot.positionMs
    val seasonNumber = activeSeasonNumber
    val episodeNumber = activeEpisodeNumber
    val episodeTitle = activeEpisodeTitle
    val isEpisode = seasonNumber != null && episodeNumber != null

    LaunchedEffect(runtime.title, runtime.poster, seasonNumber, episodeNumber, episodeTitle, playbackSnapshot.isPlaying) {
        val episodeLabel = if (isEpisode) {
            val base = "S${seasonNumber}E${episodeNumber}"
            if (!episodeTitle.isNullOrBlank()) "$base - $episodeTitle" else base
        } else {
            null
        }
        AppPresenceState.publish(
            PresenceSnapshot.Player(
                title = runtime.title,
                episodeLabel = episodeLabel,
                posterUrl = runtime.poster,
                isPlaying = playbackSnapshot.isPlaying,
                positionMs = playbackSnapshot.positionMs,
                durationMs = playbackSnapshot.durationMs,
            ),
        )
    }

    val currentGestureFeedback = liveGestureFeedback ?: gestureFeedback
    val isP2pPlaybackActive = activeTorrentInfoHash != null
    val p2pConnecting = p2pStreamingState as? P2pStreamingState.Connecting
    val p2pStats = p2pStreamingState as? P2pStreamingState.Streaming
    val p2pPeerInfo = p2pStats?.let { stats ->
        org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_peer_info,
            stats.seeds,
            stats.peers,
        )
    }
    val p2pDownloadSpeed = p2pStats?.let { formatP2pSpeed(it.downloadSpeed) }
    val p2pLoadingBytes = p2pStats?.let { maxOf(it.downloadedBytes, it.deliveredBytes) } ?: 0L
    val connectingPeerInfo = p2pConnecting?.let { state ->
        org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_peer_info,
            state.seeds,
            state.peers,
        )
    }
    val p2pInitialLoadingMessage = when {
        !isP2pPlaybackActive || initialLoadCompleted -> null
        p2pConnecting != null -> {
            if (p2pSettingsUiState.hideTorrentStats) {
                p2pConnectingPhaseLabel(p2pConnecting.phase)
            } else {
                org.jetbrains.compose.resources.stringResource(
                    nuvio.composeapp.generated.resources.Res.string.player_torrent_connecting_status,
                    p2pConnectingPhaseLabel(p2pConnecting.phase),
                    connectingPeerInfo.orEmpty(),
                    formatP2pSpeed(p2pConnecting.downloadSpeed),
                )
            }
        }
        p2pStats != null -> {
            if (p2pSettingsUiState.hideTorrentStats) {
                null
            } else {
                org.jetbrains.compose.resources.stringResource(
                    nuvio.composeapp.generated.resources.Res.string.player_torrent_loading_status,
                    formatP2pMegabytes(p2pLoadingBytes),
                    p2pPeerInfo.orEmpty(),
                    p2pDownloadSpeed.orEmpty(),
                )
            }
        }
        else -> org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_starting_engine,
        )
    }
    val bufferedAheadMs = (playbackSnapshot.bufferedPositionMs - playbackSnapshot.positionMs)
        .coerceAtLeast(0L)
    val p2pInitialLoadingProgress = when {
        !isP2pPlaybackActive || initialLoadCompleted || p2pStats == null -> null
        else -> p2pInitialLoadingProgress(
            bufferedAheadMs = bufferedAheadMs,
            downloadedBytes = p2pStats.downloadedBytes,
            deliveredBytes = p2pStats.deliveredBytes,
        )
    }
    val showP2pRebufferStats = isP2pPlaybackActive &&
        initialLoadCompleted &&
        playbackSnapshot.isLoading &&
        p2pStats != null &&
        !p2pSettingsUiState.hideTorrentStats
    val p2pRebufferMessage = when {
        !showP2pRebufferStats -> null
        else -> {
            val bufferedSeconds = ((playbackSnapshot.bufferedPositionMs - playbackSnapshot.positionMs) / 1000L)
                .coerceAtLeast(0L)
            "${bufferedSeconds}s buffered · ${p2pPeerInfo.orEmpty()} · ${p2pDownloadSpeed.orEmpty()}"
        }
    }
    val p2pRebufferProgress = when {
        !showP2pRebufferStats -> null
        else -> {
            val bufferedSeconds = ((playbackSnapshot.bufferedPositionMs - playbackSnapshot.positionMs) / 1000f)
                .coerceAtLeast(0f)
            (bufferedSeconds / 10f).coerceIn(0f, 1f)
        }
    }
    val playerSurfaceSourceUrl = if (isP2pPlaybackActive) p2pResolvedSourceUrl else activeSourceUrl
    val initialPositionRequestKey = currentInitialPositionRequestKey()
    val currentPlayerSurfaceSource = playerSurfaceSourceUrl?.let { sourceUrl ->
        PlayerSurfaceSource(
            sourceUrl = sourceUrl,
            sourceAudioUrl = activeSourceAudioUrl,
            sourceHeaders = activeSourceHeaders,
            sourceResponseHeaders = activeSourceResponseHeaders,
            clearKeys = activeStream?.behaviorHints?.clearKeys,
            externalSubtitles = externalSubtitles,
            streamType = activeStreamType,
            initialPositionMs = activeInitialPositionMs.takeIf { it > 0L },
            initialProgressFraction = activeInitialProgressFraction,
            initialPositionRequestKey = initialPositionRequestKey,
        )
    }
    val renderPlayerSurface = shouldRenderPlayerSurface(
        hasCurrentSource = currentPlayerSurfaceSource != null,
        hasLifecycleController = playerLifecycleController != null,
        releaseInFlight = playerReleaseSurfaceRetention.inFlight,
        desktop = isDesktop,
    )
    val openingOverlayWanted = playerSettingsUiState.showLoadingOverlay &&
        !initialLoadCompleted &&
        errorMessage == null
    val episodeText = if (seasonNumber != null && episodeNumber != null && !episodeTitle.isNullOrBlank()) {
        stringResource(
            Res.string.compose_player_episode_title_format,
            seasonNumber,
            episodeNumber,
            episodeTitle.orEmpty(),
        )
    } else {
        ""
    }
    val allFilterLabel = stringResource(Res.string.collections_tab_all)
    val playingLabel = stringResource(Res.string.compose_player_playing)
    val sourceFilters = buildPlayerControlFilters(
        allLabel = allFilterLabel,
        selectedFilter = null,
    )
    val sourceItems = buildPlayerControlSourceItems()
    val episodeItems = buildPlayerControlEpisodeItems()
    val episodeSeasons = buildPlayerControlSeasonItems(episodeItems)
    val episodeStreamFilters = buildPlayerControlEpisodeStreamFilters(
        allLabel = allFilterLabel,
        selectedFilter = null,
    )
    val episodeStreamItems = buildPlayerControlEpisodeStreamItems()
    val playerControlAddonSubtitles = buildPlayerControlAddonSubtitleItems()
    val playerControlSubtitleSelection = buildPlayerControlSubtitleSelection()
    val playerControlAutoSyncCues = buildPlayerControlSubtitleCueItems()
    val themeColors = MaterialTheme.nuvio.colors
    val selectedEpisodeLabel = episodeStreamsPanelState.selectedEpisode?.let { selected ->
        val selectedCode = selected.playerControlsEpisodeCode()
        buildString {
            append(selectedCode)
            if (selected.title.isNotBlank()) {
                if (isNotEmpty()) append(" • ")
                append(selected.title)
            }
        }
    }.orEmpty()
    val nativeSkipInterval = activeSkipInterval.takeIf {
        initialLoadCompleted && !pausedOverlayVisible && !skipIntervalDismissed
    }
    val nativeSkipAction = nativeSkipInterval?.internalSkipAction(skipIntervals, playbackSnapshot.durationMs)
    val nextEpisodeForControls = nextEpisodeInfo.takeIf { 
        isSeries && (showNextEpisodeCard || nextEpisodeAutoPlaySearching || nextEpisodeAutoPlayCountdown != null ||
            stillWatchingCountdown != null)
    }
    val nextEpisodeStatus = when {
        nextEpisodeForControls == null -> ""
        stillWatchingCountdown != null ->
            stringResource(Res.string.player_still_watching_countdown, stillWatchingCountdown ?: 0)
        !nextEpisodeForControls.hasAired && !nextEpisodeForControls.unairedMessage.isNullOrBlank() ->
            nextEpisodeForControls.unairedMessage.orEmpty()
        nextEpisodeAutoPlaySearching -> stringResource(Res.string.player_next_episode_finding_source)
        !nextEpisodeAutoPlaySourceName.isNullOrBlank() && nextEpisodeAutoPlayCountdown != null ->
            stringResource(
                Res.string.player_next_episode_playing_via_countdown,
                nextEpisodeAutoPlaySourceName.orEmpty(),
                nextEpisodeAutoPlayCountdown ?: 0,
            )
        else -> ""
    }
    val partyControls = if (isDesktop) rememberPartyControlsState() else PlayerControlPartyState()
    val playerBadges = if (isDesktop) rememberPlayerBadges() else emptyList()
    val installedSubtitleFonts = remember(showSubtitleModal, subtitleFontsRevision) { if (isDesktop) SubtitleFonts.installed() else emptyList() }
    if (isDesktop) {
        val importSubtitleFont = rememberSubtitleFontImporter { result ->
            subtitleFontImportFailed = result.isFailure
            result.getOrNull()?.let {
                subtitleFontsRevision++
                updateActiveSubtitleStyle { style -> style.copy(appearance = style.appearance.copy(fontId = it.id)) }
            }
        }
        LaunchedEffect(subtitleFontImportToken) {
            if (subtitleFontImportToken > 0) importSubtitleFont()
        }
    }
    val subtitleFontItems = BuiltInSubtitleFonts.map {
        PlayerControlSubtitleFont(it, subtitleFontLabel(it, installedSubtitleFonts))
    } + installedSubtitleFonts.map { PlayerControlSubtitleFont(it.id, it.name) }
    val streamInfoSections = if (isDesktop) {
        rememberStreamInfoSections(
            addonName = activeProviderName,
            addonLogo = activeAddonLogo,
            streamName = activeStreamTitle,
            streamDescription = activeStreamSubtitle,
            playbackEngine = playerController?.playbackEngine,
            serverPlayback = serverPlaybackSummary(),
            mediaInfo = streamMediaInfo,
            audioTrack = audioTracks.firstOrNull { it.index == selectedAudioIndex },
            subtitleTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }.takeIf { !useCustomSubtitles },
            addonSubtitle = selectedAddonSubtitle.takeIf { useCustomSubtitles },
        )
    } else emptyList()
    val controlChapters = chapters.mapIndexed { index, chapter ->
        PlayerControlChapter(
            startMs = chapter.startMs,
            title = chapter.title ?: stringResource(Res.string.compose_player_chapter_number, index + 1),
        )
    }
    val playerControlsState = PlayerControlsState(
        chapters = controlChapters,
        chapterTitleEnabled = playerSettingsUiState.chapterTitleEnabled,
        chaptersLabel = stringResource(Res.string.compose_player_chapters),
        chaptersPanelTitle = stringResource(Res.string.compose_player_panel_chapters, chapters.size),
        chapterRemainingTemplate = stringResource(Res.string.compose_player_chapter_remaining, "{time}"),
        autoSyncedLabel = stringResource(Res.string.autosync_label_synced),
        subtitleSyncState = playerControlSubtitleSelection.syncState,
        subtitleSyncStateLabel = playerControlSubtitleSelection.syncStateLabel,
        subtitleSyncStatusTitle = stringResource(Res.string.autosync_status_title),
        streamInfoLabel = stringResource(Res.string.cd_stream_info),
        streamInfoSections = streamInfoSections,
        title = title,
        episodeText = episodeText,
        streamTitle = activeStreamTitle,
        providerName = activeProviderName,
        pauseOverlayEnabled = playerSettingsUiState.pauseOverlayEnabled && stillWatchingCountdown == null,
        pauseOverlayWatchingLabel = stringResource(Res.string.compose_player_youre_watching),
        pauseOverlayLogo = logo,
        pauseOverlayEpisodeInfo = if (seasonNumber != null && episodeNumber != null) {
            stringResource(Res.string.compose_player_episode_code_full, seasonNumber, episodeNumber)
        } else {
            activeProviderName
        },
        pauseOverlayEpisodeTitle = activeEpisodeTitle.orEmpty(),
        pauseOverlayDescription = (activePauseDescription ?: activeStreamSubtitle).orEmpty(),
        resizeModeLabel = stringResource(resizeMode.labelRes),
        playbackSpeedLabel = formatPlaybackSpeedLabel(playbackSnapshot.playbackSpeed),
        holdToSpeedEnabled = playerSettingsUiState.holdToSpeedEnabled && !partyControls.synced && liveSpeedAllowed(),
        holdToSpeedValue = playerSettingsUiState.holdToSpeedValue,
        subtitlesLabel = stringResource(Res.string.compose_player_subs),
        audioLabel = stringResource(Res.string.compose_player_audio),
        sourcesLabel = stringResource(Res.string.compose_player_sources),
        episodesLabel = stringResource(Res.string.compose_player_episodes),
        externalPlayerLabel = stringResource(Res.string.streams_open_external_player),
        playLabel = stringResource(Res.string.detail_btn_play),
        pauseLabel = stringResource(Res.string.compose_action_pause),
        closeLabel = stringResource(Res.string.compose_player_close),
        mutedLabel = stringResource(Res.string.compose_player_muted),
        muteLabel = stringResource(Res.string.compose_player_mute),
        unmuteLabel = stringResource(Res.string.compose_player_unmute),
        showRemainingTimeLabel = stringResource(Res.string.compose_player_show_remaining_time),
        showElapsedTimeLabel = stringResource(Res.string.compose_player_show_elapsed_time),
        volumeLevelLabelFormat = stringResource(Res.string.compose_player_volume_level, "%s"),
        lockLabel = stringResource(Res.string.compose_player_lock_controls),
        unlockLabel = stringResource(Res.string.compose_player_unlock_controls),
        submitIntroLabel = stringResource(Res.string.submit_intro_action),
        videoSettingsLabel = stringResource(Res.string.player_action_video_settings),
        tapToUnlockLabel = stringResource(Res.string.compose_player_tap_to_unlock),
        pipLabel = stringResource(Res.string.compose_player_picture_in_picture),
        pipPlaceholderTitle = stringResource(Res.string.compose_player_pip_placeholder_title),
        pipRestoreLabel = stringResource(Res.string.compose_player_pip_restore),
        pipWindowTitle = stringResource(Res.string.compose_player_pip_window_title),
        playbackErrorTitle = stringResource(Res.string.compose_player_playback_error),
        playbackErrorMessage = errorMessage.orEmpty(),
        playbackErrorActionLabel = stringResource(Res.string.compose_player_go_back),
        playbackErrorRetryLabel = if (vodStartFailed || liveReconnectFailed) stringResource(Res.string.compose_player_retry) else "",
        playbackErrorReportLabel = if (errorMessage == null) "" else {
            nativeErrorReportLabel?.takeIf { nativeErrorReportFor == errorMessage } ?: stringResource(Res.string.report_send)
        },
        playbackErrorPlayWithoutAudioLabel = if (errorMessage != null && audioOnlyFallbackAvailable) {
            stringResource(Res.string.compose_player_play_without_audio)
        } else {
            ""
        },
        sourcesPanelTitle = stringResource(Res.string.compose_player_panel_sources),
        episodesPanelTitle = stringResource(Res.string.compose_player_panel_episodes),
        streamsPanelTitle = stringResource(Res.string.compose_player_panel_streams),
        allFilterLabel = allFilterLabel,
        reloadLabel = stringResource(Res.string.compose_action_reload),
        backLabel = stringResource(Res.string.action_back),
        panelCloseLabel = stringResource(Res.string.action_close),
        cancelLabel = stringResource(Res.string.action_cancel),
        playingLabel = playingLabel,
        noStreamsLabel = stringResource(Res.string.compose_player_no_streams_found),
        noEpisodesLabel = stringResource(Res.string.compose_player_no_episodes_available),
        submitIntroPanelTitle = stringResource(Res.string.submit_intro_title),
        submitIntroSegmentTypeLabel = stringResource(Res.string.submit_intro_segment_type_label),
        submitIntroSegmentIntroLabel = stringResource(Res.string.submit_intro_segment_intro),
        submitIntroSegmentRecapLabel = stringResource(Res.string.submit_intro_segment_recap),
        submitIntroSegmentOutroLabel = stringResource(Res.string.submit_intro_segment_outro),
        submitIntroStartTimeLabel = stringResource(Res.string.submit_intro_start_time_label),
        submitIntroEndTimeLabel = stringResource(Res.string.submit_intro_end_time_label),
        submitIntroCaptureLabel = stringResource(Res.string.submit_intro_capture_button),
        submitIntroSubmitLabel = stringResource(Res.string.submit_intro_button_submit),
        p2pConsentTitle = stringResource(Res.string.p2p_consent_title),
        p2pConsentBody = stringResource(Res.string.p2p_consent_body),
        p2pConsentEnableLabel = stringResource(Res.string.p2p_consent_enable),
        p2pConsentCancelLabel = stringResource(Res.string.p2p_consent_cancel),
        speedPanelTitle = stringResource(Res.string.compose_player_speed),
        audioTracksPanelTitle = stringResource(Res.string.compose_player_audio_tracks),
        noAudioTracksLabel = stringResource(Res.string.compose_player_no_audio_tracks_available),
        subtitlesPanelTitle = stringResource(Res.string.compose_player_subtitles),
        subtitleLanguagesLabel = stringResource(Res.string.compose_player_languages),
        subtitleBuiltInTabLabel = stringResource(Res.string.compose_player_built_in),
        subtitleAddonsTabLabel = stringResource(Res.string.addon_title),
        subtitleStyleTabLabel = stringResource(Res.string.compose_player_style),
        customSubtitleStyleLabel = stringResource(Res.string.subtitle_customize_ass),
        forcedLabel = stringResource(Res.string.settings_playback_option_forced),
        noneLabel = stringResource(Res.string.compose_player_none),
        noSubtitlesLabel = stringResource(Res.string.compose_player_no_subtitles_found),
        subtitleDelayLabel = stringResource(Res.string.compose_player_subtitle_delay),
        resetLabel = stringResource(Res.string.compose_player_reset),
        autoSyncLabel = stringResource(Res.string.compose_player_auto_sync),
        reloadSmallLabel = stringResource(Res.string.compose_player_reload),
        captureLineLabel = stringResource(Res.string.compose_player_capture_line),
        selectAddonSubtitleFirstLabel = stringResource(Res.string.compose_player_select_addon_subtitle_first),
        loadingSubtitleLinesLabel = stringResource(Res.string.compose_player_loading_lines),
        fontSizeLabel = stringResource(Res.string.compose_player_font_size),
        outlineLabel = stringResource(Res.string.compose_player_outline),
        boldLabel = stringResource(Res.string.compose_player_bold),
        bottomOffsetLabel = stringResource(Res.string.compose_player_bottom_offset),
        sidePaddingLabel = stringResource(Res.string.player_subtitle_side_padding),
        colorLabel = stringResource(Res.string.compose_player_color),
        textOpacityLabel = stringResource(Res.string.compose_player_text_opacity),
        outlineColorLabel = stringResource(Res.string.compose_player_outline_color),
        fontLabel = stringResource(Res.string.subtitle_font),
        backgroundColorLabel = stringResource(Res.string.settings_playback_subtitle_background_color),
        backgroundOpacityLabel = stringResource(Res.string.subtitle_background_opacity),
        fontImportLabel = stringResource(Res.string.subtitle_font_import),
        fontImportHint = stringResource(Res.string.subtitle_font_import_hint),
        fontImportError = stringResource(Res.string.subtitle_font_import_error),
        doneLabel = stringResource(Res.string.action_done),
        fontRemoveLabel = stringResource(Res.string.subtitle_font_remove, "{name}"),
        subtitleFontImportFailed = subtitleFontImportFailed,
        shadowLabel = stringResource(Res.string.subtitle_shadow),
        shadowOpacityLabel = stringResource(Res.string.subtitle_shadow_opacity),
        shadowSizeLabel = stringResource(Res.string.subtitle_shadow_size),
        subtitleFonts = if (isDesktop) subtitleFontItems else emptyList(),
        noSubtitleLinesFoundLabel = stringResource(Res.string.compose_player_no_subtitle_lines_found),
        resetDefaultsLabel = stringResource(Res.string.subtitle_reset_appearance),
        onLabel = stringResource(Res.string.compose_action_on),
        offLabel = stringResource(Res.string.compose_action_off),
        themeAccentColor = themeColors.accent.toCssColorString(),
        themeAccentGradientColors = MaterialTheme.themePalette.accentGradient
            .takeIf { it.size > 1 }
            .orEmpty()
            .map { it.toCssColorString() },
        themeAccentStrongColor = themeColors.accentStrong.toCssColorString(),
        themeOnAccentColor = themeColors.onAccent.toCssColorString(),
        themeFocusColor = themeColors.focusRing.toCssColorString(),
        themeSelectedSurfaceColor = themeColors.accent.copy(alpha = 0.24f).toCssColorString(),
        themeSelectedSurfaceHoverColor = themeColors.accent.copy(alpha = 0.34f).toCssColorString(),
        themeSelectedRingColor = themeColors.accent.copy(alpha = 0.35f).toCssColorString(),
        themeTimelineFillColor = themeColors.playerTimelineFill.toCssColorString(),
        themeTimelineTrackColor = themeColors.playerTimelineTrack.toCssColorString(),
        themeBufferingColor = themeColors.playerBuffering.toCssColorString(),
        themeBufferingTrackColor = themeColors.playerBuffering.copy(alpha = 0.35f).toCssColorString(),
        themeControlForegroundColor = themeColors.playerControlsForeground.toCssColorString(),
        themeSurfaceElevatedColor = themeColors.surfaceElevated.toCssColorString(),
        themeSurfaceCardColor = themeColors.surfaceCard.toCssColorString(),
        themeSurfacePopoverColor = themeColors.surfacePopover.toCssColorString(),
        themeTextPrimaryColor = themeColors.textPrimary.toCssColorString(),
        themeTextSecondaryColor = themeColors.textSecondary.toCssColorString(),
        themeTextMutedColor = themeColors.textMuted.toCssColorString(),
        themeBorderDefaultColor = themeColors.borderDefault.toCssColorString(),
        themeDangerColor = themeColors.danger.toCssColorString(),
        isPlaying = playbackSnapshot.isPlaying,
        isLoading = playbackSnapshot.isLoading,
        playbackResyncToken = playerControlsPlaybackResyncToken,
        isLocked = playerControlsLocked,
        lockedOverlayVisible = lockedOverlayVisible,
        controlsVisible = controlsVisible && !playerControlsLocked,
        parentalWarnings = parentalWarnings,
        showParentalGuide = showParentalGuide,
        showSubmitIntro = isSeries &&
            playerSettingsUiState.introSubmitEnabled &&
            playerSettingsUiState.introDbApiKey.isNotBlank() &&
            !activeSubmitIntroImdbId().isNullOrBlank(),
        showVideoSettings = isIos,
        showSources = activeVideoId != null,
        showEpisodes = isSeries,
        showExternalPlayer = if (isDesktop) canOpenExternalPlayer() else args.onOpenInExternalPlayer != null,
        durationMs = playbackSnapshot.durationMs,
        positionMs = displayedPositionMs,
        bufferedPositionMs = playbackSnapshot.bufferedPositionMs.coerceAtLeast(0L),
        sourceIsLoading = sourceStreamsState.isAnyLoading,
        sourceFilters = sourceFilters,
        sourceItems = sourceItems,
        episodeItems = episodeItems,
        episodeSeasons = episodeSeasons,
        episodeStreamsVisible = episodeStreamsPanelState.showStreams,
        episodeStreamsIsLoading = episodeStreamsRepoState.isAnyLoading,
        selectedEpisodeLabel = selectedEpisodeLabel,
        episodeStreamFilters = episodeStreamFilters,
        episodeStreamItems = episodeStreamItems,
        blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
        submitIntroSegmentType = submitIntroSegmentType,
        submitIntroContentKey = activeSubmitIntroContentKey(),
        submitIntroStartTime = submitIntroStartTimeStr,
        submitIntroEndTime = submitIntroEndTimeStr,
        isSubmitIntroSubmitting = isSubmitIntroSubmitting,
        submitIntroStatusMessage = submitIntroStatusMessage.orEmpty(),
        showP2pConsent = playerControlsPendingP2pSwitch != null,
        subtitleActiveTab = activeSubtitleTab.name,
        subtitleLanguageItems = playerControlSubtitleSelection.languages,
        subtitleOptionItems = playerControlSubtitleSelection.options,
        selectedSubtitleLanguageKey = playerControlSubtitleSelection.selectedLanguageKey,
        selectedSubtitleOptionId = playerControlSubtitleSelection.selectedOptionId,
        addonSubtitleItems = playerControlAddonSubtitles,
        isLoadingAddonSubtitles = isLoadingAddonSubtitles,
        selectedAddonSubtitleId = selectedAddonSubtitleId.orEmpty(),
        useCustomSubtitles = useCustomSubtitles,
        showCustomSubtitleStyleToggle = isAssSubtitleStyleActive && playerController?.supportsAssStyleCustomization == true,
        customSubtitleStylingEnabled = activeSubtitleStyle.appearance.customizeAss,
        subtitleStyle = activeSubtitleStyle,
        subtitleDelayMs = subtitleDelayMs,
        // F58 / F4a: no speed at the live edge; the audio delay row when the engine can shift audio.
        speedAvailable = liveSpeedAllowed(),
        audioDelayAvailable = playerController?.supportsAudioDelay == true,
        audioDelayMs = audioDelayMs,
        audioDelayLabel = stringResource(Res.string.compose_player_audio_delay),
        hasSelectedAddonSubtitle = selectedAddonSubtitle != null,
        subtitleAutoSyncCapturedPositionMs = subtitleAutoSyncState.capturedPositionMs ?: -1L,
        subtitleAutoSyncCues = playerControlAutoSyncCues,
        subtitleAutoSyncIsLoading = subtitleAutoSyncState.isLoading,
        subtitleAutoSyncErrorMessage = subtitleAutoSyncState.errorMessage.orEmpty(),
        closeModalsToken = playerControlsCloseModalsToken,
        submitIntroSuccessToken = playerControlsSubmitIntroSuccessToken,
        notificationMessage = playerNotificationMessage,
        notificationToken = playerNotificationToken,
        party = partyControls,
        badges = playerBadges,
        showOpeningOverlay = openingOverlayWanted,
        openingArtwork = background ?: poster,
        openingLogo = logo,
        openingTitle = title,
        openingMessage = if (playerSettingsUiState.showPlayerLoadingStatus) {
            p2pInitialLoadingMessage ?: playerLoadingStatusMessage(
                showStatus = true,
                controllerReady = playerController != null,
                snapshot = playbackSnapshot,
            )
        } else null,
        openingProgress = p2pInitialLoadingProgress,
        skipPromptVisible = nativeSkipInterval != null && !playerControlsLocked,
        skipPromptLabel = if (nativeSkipAction?.skipsToPostCredits == true) {
            stringResource(Res.string.player_skip_to_post_credits)
        } else {
            skipPromptLabel(nativeSkipInterval?.type)
        },
        skipPromptStartMs = ((nativeSkipInterval?.startTime ?: 0.0) * 1000).toLong().coerceAtLeast(0L),
        skipPromptEndMs = nativeSkipAction?.targetMs?.coerceAtLeast(0L) ?: 0L,
        skipPromptDismissed = skipIntervalDismissed,
        nextEpisodeVisible = nextEpisodeForControls != null && (!playerControlsLocked || stillWatchingCountdown != null),
        nextEpisodeHeaderLabel = if (stillWatchingCountdown != null) {
            stringResource(Res.string.player_still_watching_title)
        } else {
            stringResource(Res.string.player_next_episode)
        },
        nextEpisodeTitle = nextEpisodeForControls?.let {
            stringResource(
                Res.string.compose_player_episode_title_format,
                it.season,
                it.episode,
                it.title,
            )
        }.orEmpty(),
        nextEpisodeThumbnail = nextEpisodeForControls?.thumbnail.orEmpty(),
        nextEpisodeThumbnailBlurred = metaScreenSettingsUiState.blurUnwatchedEpisodes && nextEpisodeInfo?.isWatched == false,
        nextEpisodeStatus = nextEpisodeStatus,
        nextEpisodeActionLabel = if (nextEpisodeForControls?.hasAired == true) {
            stringResource(Res.string.detail_btn_play)
        } else {
            stringResource(Res.string.player_next_episode_unaired)
        },
        nextEpisodePlayable = nextEpisodeInfo?.hasAired == true,
        nextEpisodeExitLabel = if (stillWatchingCountdown != null) {
            stringResource(Res.string.player_still_watching_exit)
        } else {
            ""
        },
    )
    val gestureCallbacks = rememberSurfaceGestureCallbacks()
    val fold = LocalFold.current?.takeIf { !isInPip }
    val videoModifier = if (fold != null) Modifier.fillMaxWidth().height(fold.top) else Modifier.fillMaxSize()
    val panelModifier = if (fold != null) Modifier.fillMaxSize().padding(top = fold.bottom) else Modifier.fillMaxSize()
    val playbackGesturesEnabled = !isDesktop && !isInPip && initialLoadCompleted && errorMessage == null
    val enableSurfaceGestures = !isDesktop && !isInPip

    BindAutoSyncRuntimeEffects() // AutoSync hook

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = partyPanelInset)
            .clipToBounds()
            .onSizeChanged { layoutSize = it }
            .then(
                if (enableSurfaceGestures) {
                    Modifier
                        .playerSurfaceTapGestures(
                            layoutSize = layoutSize,
                            playbackGesturesEnabled = playbackGesturesEnabled,
                            playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                            onSurfaceTap = gestureCallbacks.onSurfaceTap,
                            onSurfaceDoubleTap = gestureCallbacks.onSurfaceDoubleTap,
                            activateHoldToSpeedState = gestureCallbacks.activateHoldToSpeed,
                            deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                            revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
                        )
                        .playerSurfaceDragGestures(
                            gestureController = gestureController,
                            layoutSize = layoutSize,
                            playbackGesturesEnabled = playbackGesturesEnabled,
                            sideGestureSystemEdgeExclusionPx = sideGestureSystemEdgeExclusionPx,
                            horizontalSeekSystemEdgeExclusionPx = horizontalSeekSystemEdgeExclusionPx,
                            playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                            touchGesturesEnabledState = gestureCallbacks.touchGesturesEnabled,
                            isHoldToSpeedGestureActiveState = gestureCallbacks.isHoldToSpeedGestureActive,
                            currentPositionMsState = gestureCallbacks.currentPositionMs,
                            currentDurationMsState = gestureCallbacks.currentDurationMs,
                            deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                            showHorizontalSeekPreviewState = gestureCallbacks.showHorizontalSeekPreview,
                            showBrightnessFeedbackState = gestureCallbacks.showBrightnessFeedback,
                            showVolumeFeedbackState = gestureCallbacks.showVolumeFeedback,
                            clearLiveGestureFeedbackState = gestureCallbacks.clearLiveGestureFeedback,
                            revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
                            commitHorizontalSeekState = gestureCallbacks.commitHorizontalSeek,
                        )
                } else {
                    Modifier
                }
            ),
    ) {
        // Live channels reached through the full player (rather than the docked Live TV screen)
        // can wedge the same way, with no error for any existing report path to see.
        val isLiveStream = activeStreamType.equals("live", ignoreCase = true)
        val freezeReporter = remember { LivePlaybackFreezeReporter() }
        // Decode-health telemetry (reporting only): one reporter per player session, fed from the same snapshots.
        val decodeHealthReporter = remember { newDecodeHealthReporter() }
        val freezeReconnector = remember { LivePlaybackReconnector(freezeReporter) }
        // The ladder belongs to the channel: a zap or the viewer's Retry starts it over; the
        // pipeline's own reconnects and re-mints (a new URL every time) never do.
        LaunchedEffect(activeVideoId) { freezeReconnector.onChannelChanged() }
        LaunchedEffect(liveUserRetryGeneration) {
            if (liveUserRetryGeneration > 0) freezeReconnector.onUserRetry()
        }
        // Desktop draws the native video over Compose, so the reconnect line rides the native controls' toast:
        // one notice per attempt ("Reconnecting… (attempt N of M) · reason"); the give-up stays the error modal.
        val reconnectStatus by freezeReconnector.status.collectAsState()
        LaunchedEffect(reconnectStatus) {
            liveReconnectStatus = reconnectStatus
            val status = reconnectStatus ?: return@LaunchedEffect
            playerNotificationMessage = org.jetbrains.compose.resources.getString(
                nuvio.composeapp.generated.resources.Res.string.player_live_reconnecting_attempt, status.attempt, status.maxAttempts,
            ) + " · " + org.jetbrains.compose.resources.getString(status.reason.resource())
            playerNotificationToken += 1L
        }
        // B315: a live picture that stopped moving says so within LiveStallWatch.INDICATOR_AFTER_MS, before the ladder
        // starts (6 s) and whatever the engine's own loading flag says. Same native-controls notice as the reconnect line.
        val liveStall by freezeReconnector.stall.collectAsState()
        LaunchedEffect(liveStall) {
            if (liveStall != com.nuvio.app.core.analytics.LiveStallIndicator.STALLED || freezeReconnector.status.value != null) {
                return@LaunchedEffect
            }
            playerNotificationMessage = org.jetbrains.compose.resources.getString(
                nuvio.composeapp.generated.resources.Res.string.player_loading_buffering,
            )
            playerNotificationToken += 1L
        }
        val singleUseLink = remember(activeVideoId, isLiveStream) {
            LiveLinkReconnectPolicy.modeFor(
                isStalkerSource = activeVideoId?.let {
                    com.nuvio.app.core.contracts.StreamSourceAccess.current().isStalkerSource(it)
                } == true,
                isLive = isLiveStream,
            ) == LiveLinkReconnectPolicy.Mode.SINGLE_USE
        }
        // AutoSync reads the stream URL itself (Range requests): never for an own-source (IPTV/Stalker/
        // Xtream), live or catch-up link (a catch-up replay stays streamType "live" here), which a side
        // request can spend or drop.
        val autoSyncMayProbeSource = remember(activeVideoId, activeProviderAddonId, activeStreamType, contentType, singleUseLink) {
            com.nuvio.app.features.autosync.AutoSyncSourcePolicy.mayProbe(
                activeVideoId = activeVideoId,
                providerAddonId = activeProviderAddonId,
                streamType = activeStreamType,
                contentType = contentType,
                singleUseLink = singleUseLink,
            )
        }
        val liveReconnectFailedMessage = stringResource(Res.string.player_live_reconnect_failed)
        // B309/B315 backstop (bounded-load rule 3, same as LiveTvScreen): while the picture is stalled, a reconnect that
        // tears the engine down emits no snapshot, so the incident clock is also ticked here and still ends in the
        // terminal error with Retry. Runs only while stalled and composed; it makes no request.
        // STARTED, not RESUMED: picture-in-picture is watching, the background is not (6CGW8YVP).
        val stallLifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(activeVideoId, liveStall, isLiveStream, stallLifecycleOwner) {
            if (!isLiveStream || liveStall != com.nuvio.app.core.analytics.LiveStallIndicator.STALLED) return@LaunchedEffect
            stallLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { // ends when the effect leaves composition (delay is cancellable); makes no request
                    delay(1_000L)
                    if (freezeReconnector.onStallTick(com.nuvio.app.features.trakt.TraktPlatformClock.nowEpochMs())) {
                        liveReconnectFailed = true
                        errorMessage = liveReconnectFailedMessage
                        return@repeatOnLifecycle
                    }
                }
            }
        }
        // Reset per source so a reconnect or source switch records a fresh start; the persisted
        // side of the breadcrumb is what says "died while streaming" on the next launch.
        val playbackStartRecorded = remember(playerSurfaceSourceUrl) { mutableStateOf(false) }
        // Time to first frame runs from the moment this source was asked for (a failover or Retry on the same source
        // keeps counting: the viewer waited that long). The first-frame signal is the app's own start policy.
        val ttffMark = remember(playerSurfaceSourceUrl) { TimeSource.Monotonic.markNow() }
        DisposableEffect(playerSurfaceSourceUrl) {
            onDispose {
                if (isLiveStream) freezeReporter.onLiveSnapshotStopped(playbackSnapshot)
                Breadcrumbs.playbackStopped()
            }
        }

        val playbackKey = activePlaybackKey
        val sourcePlaybackKey = playbackKey.copy(playbackEngine = null)

        val resolvedAutoEngineState = remember(sourcePlaybackKey) {
            mutableStateOf<AndroidPlaybackEngine?>(null)
        }
        if (!initialLoadCompleted || resolvedAutoEngineState.value == null) {
            resolvedAutoEngineState.value = resolveAutoPlaybackEngine(
                playbackEngineSetting = playerSettingsUiState.androidPlaybackEngine,
                videoId = activeVideoId,
                streamFilename = activeTorrentFilename ?: activeStreamFilename,
                streamName = activeStreamTitle,
                streamDescription = activeStreamSubtitle,
                contentTitle = title,
                genres = playerMeta?.genres.orEmpty(),
                country = playerMeta?.country,
            )
        }
        val resolvedAutoEngine = resolvedAutoEngineState.value

        // B214/B217: a VOD start that never shows a frame ends in Failed + Retry (the engine's own
        // watchdogs cannot cover a native open that never returns). The clock counts only active
        // time (not paused or backgrounded), restarts on a new source, Retry and "Start from
        // beginning", and is kept across an engine failover (keyed on the source, not the engine).
        val vodStartFailedMessage = stringResource(Res.string.player_vod_start_failed)
        val startLifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(sourcePlaybackKey, startOverGeneration, vodStartRetryGeneration) {
            vodStartFailed = false
            val clock = StartDeadlineClock()
            clock.reset(0L)
            val origin = TimeSource.Monotonic.markNow()
            while (true) {
                delay(VodStartDeadlinePolicy.POLL_INTERVAL_MS)
                val inForeground = startLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                val elapsedMs = clock.tick(origin.elapsedNow().inWholeMilliseconds, suspended = !shouldPlay || !inForeground)
                when (
                    VodStartDeadlinePolicy.decide(
                        elapsedMs = elapsedMs,
                        started = resumePlaybackStarted,
                        isLive = isLiveStream,
                        isTorrent = activeTorrentInfoHash != null,
                        suspended = !shouldPlay || !inForeground,
                        hasError = errorMessage != null,
                        canFailover = false,
                    )
                ) {
                    // Desktop has no automatic engine failover (canFailover is always false).
                    VodStartDeadlinePolicy.Action.Wait, VodStartDeadlinePolicy.Action.FailOver -> Unit
                    VodStartDeadlinePolicy.Action.Fail -> {
                        vodStartFailed = true
                        errorMessage = vodStartFailedMessage
                        controlsVisible = !playerControlsLocked
                        // Park the engine so a late-completing open cannot play behind the dialog;
                        // Retry sets shouldPlay again.
                        shouldPlay = false
                        return@LaunchedEffect
                    }
                }
            }
        }

        // Fork: a torrent start always ends (VodStartDeadlinePolicy skips torrents, which legitimately take long).
        // Each second the engine's sample (peers, bytes) goes to TorrentStartWatch: nobody sharing or no bytes for
        // its window fails with Retry; bytes arriving keep it waiting. Time counts only while the viewer waits.
        // Re-armed per torrent and per restart (the viewer's Retry bumps p2pRestartGeneration).
        val torrentNoPeersMessage = stringResource(Res.string.torrent_error_no_peers)
        val torrentStalledMessage = stringResource(Res.string.torrent_error_stalled)
        LaunchedEffect(activeTorrentInfoHash, activeTorrentFileIdx, p2pRestartGeneration) {
            if (activeTorrentInfoHash == null) return@LaunchedEffect
            val watch = TorrentStartWatch()
            val clock = StartDeadlineClock()
            clock.reset(0L)
            val origin = TimeSource.Monotonic.markNow()
            while (true) {
                delay(TorrentStartWatch.TICK_MS)
                val inForeground = startLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                val suspended = !shouldPlay || !inForeground || errorMessage != null
                val activeMs = clock.tick(origin.elapsedNow().inWholeMilliseconds, suspended)
                val engineState = P2pStreamingEngine.state.value
                val sample = TorrentStartWatch.Sample.of(engineState)
                if (resumePlaybackStarted) {
                    reportTorrentStart(TorrentStartWatch.OUTCOME_LOADED, activeMs, sample)
                    return@LaunchedEffect
                }
                // An engine error is owned by the torrent error effect, which shows it with Retry.
                if (engineState is P2pStreamingState.Error) return@LaunchedEffect
                if (suspended) continue
                val verdict = watch.onSample(activeMs, sample)
                val outcome = TorrentStartWatch.outcomeOf(verdict) ?: continue
                reportTorrentStart(outcome, activeMs, sample)
                // Same terminal state as a torrent engine error: Retry reopens this torrent (restartTorrentStreamAt).
                torrentRetryResume = sourceSwapStart()
                P2pStreamingEngine.stopStream()
                torrentErrorFailed = true
                p2pResolvedSourceUrl = null
                playerController = null
                playerControllerSourceUrl = null
                playbackSnapshot = PlayerPlaybackSnapshot()
                initialLoadCompleted = true
                errorMessage = if (verdict == TorrentStartWatch.Verdict.NO_PEERS) torrentNoPeersMessage else torrentStalledMessage
                controlsVisible = !playerControlsLocked
                return@LaunchedEffect
            }
        }

        if (renderPlayerSurface) {
            val surfaceSource = currentPlayerSurfaceSource
            val sourceAvailable = surfaceSource != null
            // Resume and track effects identify a torrent by its logical URL, even after it resolves to HTTP.
            val controllerSourceUrl = activeSourceUrl.takeIf { sourceAvailable }
            // startOverGeneration: "Start from beginning" re-mounts the surface to reopen at 0:00.
            key(startOverGeneration) {
            PlatformPlayerSurface(
                sourceUrl = surfaceSource?.sourceUrl.orEmpty(),
                sourceAvailable = sourceAvailable,
                sourceAudioUrl = surfaceSource?.sourceAudioUrl,
                sourceHeaders = surfaceSource?.sourceHeaders.orEmpty(),
                sourceResponseHeaders = surfaceSource?.sourceResponseHeaders.orEmpty(),
                clearKeys = surfaceSource?.clearKeys,
                externalSubtitles = surfaceSource?.externalSubtitles.orEmpty(),
                streamType = surfaceSource?.streamType,
                // A live Stalker create_link is spent after its first open: the engine must not
                // re-open it after a drop; the credential refresh mints a fresh one.
                singleUseLink = singleUseLink,
                autoSyncMayProbeSource = autoSyncMayProbeSource,
                modifier = videoModifier,
                playWhenReady = shouldPlay && sourceAvailable,
                initialPositionMs = surfaceSource?.initialPositionMs,
                initialProgressFraction = surfaceSource?.initialProgressFraction,
                initialPositionRequestKey = surfaceSource?.initialPositionRequestKey,
                resizeMode = if (partyPanelInset > 0.dp) PlayerResizeMode.Fit else resizeMode,
                videoZoom = videoZoom,
                playbackEngine = playbackEngineOverride ?: resolvedAutoEngine,
                playerControlsState = playerControlsState,
                onPlayerControlsAction = { action -> handlePlayerControlsAction(action) },
                onPlayerControlsEvent = { type, value -> handlePlayerControlsEvent(type, value) },
                onPlayerControlsScrubChange = { positionMs ->
                    handlePlayerControlsScrubChange(positionMs)
                    true
                },
                onPlayerControlsScrubFinished = { positionMs ->
                    handlePlayerControlsScrubFinished(positionMs)
                    true
                },
                onInitialPositionHandled = { key, handled ->
                    if (key == currentInitialPositionRequestKey()) {
                        initialSeekApplied = handled
                    }
                },
                onControllerReady = { controller ->
                    playerController = controller.takeIf { sourceAvailable }
                    playerLifecycleController = controller
                    playerControllerSourceUrl = controllerSourceUrl
                },
                onSnapshot = { snapshot ->
                    if (!updatePlaybackSnapshot(snapshot)) return@PlatformPlayerSurface
                    refreshAudioTracksIfChanged()
                    if (!snapshot.isLoading) initialLoadCompleted = true
                    if (!resumePlaybackStarted && ResumeLoadPolicy.playbackStarted(
                            snapshot.videoProgressTicks, snapshot.hasVideoTrack, snapshot.positionMs, activeInitialPositionMs,
                        )
                    ) {
                        resumePlaybackStarted = true
                    }
                    // Re-arm the credential-refresh loop guard once the stream has genuinely recovered
                    // (played continuously well past the refresh baseline). A short-TTL link that dies
                    // ~5s after minting never reaches this threshold, so it cannot re-arm the loop.
                    if (credentialRefreshAttempts > 0 &&
                        PlayerCredentialRefreshPolicy.hasRecovered(snapshot.positionMs, credentialRefreshBaselinePositionMs)
                    ) {
                        credentialRefreshAttempts = 0
                        credentialRefreshBaselinePositionMs = 0L
                    }
                    // B296: a torrent restart that plays on for a few seconds re-arms its one retry.
                    torrentRecovery = TorrentErrorRecoveryPolicy.onProgress(torrentRecovery, snapshot.positionMs)
                    if (!playbackStartRecorded.value && LivePlaybackStartupPolicy.hasStarted(snapshot)) {
                        playbackStartRecorded.value = true
                        TelemetryAccess.current().recordPlayback(
                            PlaybackSignal.Ttff(
                                kind = if (isLiveStream) PlaybackKind.LIVE else PlaybackKind.VOD,
                                engine = PlaybackEngine.fromLabel(playerController?.getStreamInfo()?.playerEngine),
                                ms = ttffMark.elapsedNow().inWholeMilliseconds,
                            ),
                        )
                        Breadcrumbs.playbackStarted(
                            kind = if (isLiveStream) "live" else "vod",
                            engine = playerController?.getStreamInfo()?.playerEngine?.lowercase() ?: "unknown",
                            surface = LIVE_FREEZE_SURFACE_PLAYER,
                            container = LivePlaybackFreezeReporter.streamContainerOf(playerSurfaceSourceUrl),
                            nowMs = com.nuvio.app.features.trakt.TraktPlatformClock.nowEpochMs(),
                        )
                    }
                    if (isLiveStream) {
                        decodeHealthReporter.onLiveSnapshot(
                            snapshot = snapshot,
                            streamInfo = { playerController?.getTelemetryStreamInfo() },
                            streamUrl = playerSurfaceSourceUrl,
                            contentId = activeVideoId,
                            surface = LIVE_FREEZE_SURFACE_PLAYER,
                        )
                        freezeReporter.onLiveSnapshot(
                            snapshot = snapshot,
                            engine = { playerController?.getStreamInfo()?.playerEngine },
                            streamUrl = playerSurfaceSourceUrl,
                            contentId = activeVideoId,
                            surface = LIVE_FREEZE_SURFACE_PLAYER,
                            reconnector = freezeReconnector,
                            reconnect = { playerController?.retry() },
                            streamShape = { decodeHealthShape(playerController?.getTelemetryStreamInfo(), playerSurfaceSourceUrl) },
                            // Video-only freeze: the stream is still delivering audio, so reset
                            // the decoder before spending a live link on a re-resolve.
                            resetVideo = { playerController?.resetVideoPipeline() == true },
                            // Ladder exhausted: terminal error with Retry, never a black screen.
                            onGaveUp = {
                                liveReconnectFailed = true
                                errorMessage = liveReconnectFailedMessage
                            },
                        )
                    }
                    // A live channel has no end: ENDED means the upstream closed, and the
                    // reconnect above is what answers it. Pausing here would fight that, and
                    // would leave the picture frozen if the reconnect ladder is still running.
                    if (snapshot.isPlaying && !snapshot.isLoading) UsenetPlayback.onFirstFrame(activeSourceUrl)
                    if (snapshot.isEnded && !isLiveStream) {
                        shouldPlay = false
                        controlsVisible = !playerControlsLocked
                    }
                },
                onError = { message ->
                    // Only the reason code is kept (the text can carry a host): it words the reconnect notice.
                    if (isLiveStream && message != null) freezeReconnector.noteFailure(message)
                    if (message != null && tryRefreshExpiredLinkAfterError(message)) {
                        return@PlatformPlayerSurface
                    }
                    if (message != null && tryNextUsenetReleaseAfterError(message)) {
                        return@PlatformPlayerSurface
                    }
                    if (message != null && tryFallbackToNextSourceAfterError(message)) {
                        return@PlatformPlayerSurface
                    }
                    if (message != null && !isDesktop && maybeFailoverPlaybackEngine(
                            resolvedAutoEngine,
                            trigger = FallbackTrigger.fromFailureCategory(PlaybackFailureCategoryPolicy.categorize(message)),
                        )) {
                        return@PlatformPlayerSurface
                    }
                    val audioDrmError = message?.startsWith(AUDIO_DRM_ERROR_PREFIX) == true
                    val displayMessage = message?.removePrefix(AUDIO_DRM_ERROR_PREFIX)
                    audioOnlyFallbackAvailable = audioDrmError
                    errorMessage = if (audioDrmError && displayMessage != null) {
                        "$displayMessage\n\n$audioUnavailableHint"
                    } else {
                        message
                    }
                    if (message != null) {
                        scrubbingPositionMs = null
                        controlsVisible = !playerControlsLocked
                        removeFailedStreamFromCache()
                    }
                },
            )
            }
        }

        AnimatedVisibility(
            visible = (!isDesktop || playerSurfaceSourceUrl == null) && playerSettingsUiState.pauseOverlayEnabled && pausedOverlayVisible && !controlsVisible && !playerControlsLocked && !isInPip && fold == null,
            enter = fadeIn(animationSpec = tween(durationMillis = 220)),
            exit = fadeOut(animationSpec = tween(durationMillis = 180)),
        ) {
            PauseMetadataOverlay(
                title = title,
                logo = logo,
                isEpisode = isEpisode,
                seasonNumber = activeSeasonNumber,
                episodeNumber = activeEpisodeNumber,
                episodeTitle = activeEpisodeTitle,
                pauseDescription = activePauseDescription ?: activeStreamSubtitle,
                providerName = activeProviderName,
                metrics = metrics,
                horizontalSafePadding = horizontalSafePadding,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (!isDesktop) {
            RenderPlayerControls(
                displayedPositionMs = displayedPositionMs,
                isEpisode = isEpisode,
                folded = fold != null,
                modifier = panelModifier,
            )
        }
        Box(modifier = videoModifier) {
            RenderPlaybackOverlays(
                runtime = runtime,
                displayedPositionMs = displayedPositionMs,
                currentGestureFeedback = currentGestureFeedback,
                p2pInitialLoadingMessage = p2pInitialLoadingMessage,
                p2pInitialLoadingProgress = p2pInitialLoadingProgress,
                showP2pRebufferStats = showP2pRebufferStats,
                p2pRebufferMessage = p2pRebufferMessage,
                p2pRebufferProgress = p2pRebufferProgress,
                suppressOpeningOverlay = isDesktop && playerSurfaceSourceUrl != null,
                folded = fold != null,
            )
        }
    }
    Box(modifier = panelModifier) {
        if (!isDesktop) {
            RenderParty(
                runtime = runtime,
                panelWidth = partyPanelWidth,
                modal = !dockPartyPanel,
                panelVisible = showPartyPanel && !isInPip,
            )
        }
        RenderPlayerModals(displayedPositionMs = displayedPositionMs)
    }
}

@Composable
private fun p2pConnectingPhaseLabel(phase: String): String = when (phase) {
    "add_magnet" -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_fetching_metadata,
    )
    "prepare_stream", "attach_route" -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_preparing_stream,
    )
    else -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_starting_engine,
    )
}

private val PlayerScreenRuntime.activeAddonLogo: String?
    get() = addonsUiState.addons.firstNotNullOfOrNull { addon ->
        addon.manifest?.takeIf { addon.streamAddonInstanceId(it.id) == activeProviderAddonId }?.logoUrl
    }

private fun PlayerScreenRuntime.currentInitialPositionRequestKey(): String? {
    val positionMs = activeInitialPositionMs.takeIf { it > 0L }
    val start = positionMs?.toString()
        ?: activeInitialProgressFraction?.takeIf { it > 0f }?.let { "f$it" }
        ?: return null
    return "$activePlaybackIdentity:${activeVideoId.orEmpty()}:$start"
}

@Composable
private fun PlayerScreenRuntime.RenderPlayerControls(
    displayedPositionMs: Long,
    isEpisode: Boolean,
    folded: Boolean,
    modifier: Modifier,
) {
    val isInPip = rememberIsInPictureInPicture()
    val partyState by PartyRepository.state.collectAsStateWithLifecycle()
    val partyActive = partyState.party != null
    val playerBadges = if (isDesktop) emptyList() else rememberPlayerBadges()
    LaunchedEffect(folded) {
        if (folded) {
            controlsVisible = true
            showParentalGuide = false
        }
    }
    AnimatedVisibility(
        visible = PlayerChromeVisibilityPolicy.shellVisible(
            controlsVisible = controlsVisible || folded,
            showParentalGuide = showParentalGuide,
            controlsLocked = playerControlsLocked,
            inPictureInPicture = isInPip,
        ) && !(folded && isPanelOpen),
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        PlayerControlsShell(
            title = title,
            streamTitle = activeStreamTitle,
            providerName = activeProviderName,
            seasonNumber = activeSeasonNumber,
            episodeNumber = activeEpisodeNumber,
            episodeTitle = activeEpisodeTitle,
            playbackSnapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            metrics = metrics,
            resizeMode = resizeMode,
            isLocked = playerControlsLocked,
            isLive = com.nuvio.app.features.streams.normalizeStreamType(activeStreamType) == "live" ||
                contentType.equals("live", ignoreCase = true),
            useLegacyLayout = playerSettingsUiState.useLegacyPlayerLayout,
            showRemainingTime = showRemainingTime,
            onRuntimeClick = { showRemainingTime = !showRemainingTime },
            releaseInfo = metaUiState.meta?.takeIf { it.id == parentMetaId }?.releaseInfo,
            badges = playerBadges,
            hideDetails = activeSkipInterval != null && !skipIntervalDismissed,
            onInteraction = { controlsActivityTick += 1 },
            showPlaybackControls = controlsVisible,
            onLockToggle = {
                if (playerControlsLocked) unlockPlayerControls() else lockPlayerControls()
            },
            onBack = { requestBack() },
            onPartyClick = if (PartyRepository.available.collectAsStateWithLifecycle().value) {
                { openPartyPanel() }
            } else {
                null
            },
            partyActive = partyActive,
            onTogglePlayback = { togglePlayback() },
            onSeekBack = { seekBy(-10_000L) },
            onSeekForward = { seekBy(10_000L) },
            onResizeModeClick = { cycleResizeMode() },
            // F58: no speed at the live edge (this player has no live time-shift, and catch-up plays in Live TV).
            onSpeedClick = if (liveSpeedAllowed()) ({ cyclePlaybackSpeed() }) else null,
            onSubtitleClick = {
                refreshTracks()
                showSubtitleModal = true
            },
            onAudioClick = {
                refreshTracks()
                showAudioModal = true
            },
            onVideoSettingsClick = if (isIos) {
                {
                    showVideoSettingsModal = true
                    controlsVisible = true
                }
            } else {
                null
            },
            onSourcesClick = if (activeVideoId != null) { { openSourcesPanel() } } else null,
            onEpisodesClick = if (isSeries) { { openEpisodesPanel() } } else null,
            // One Next action for both layouts: the fork's manual flow (card shown, no countdown),
            // gated like upstream so it can't race an auto-advance that is already resolving.
            onNextEpisodeClick = if (
                isSeries && nextEpisodeInfo?.hasAired == true &&
                !nextEpisodeAutoPlaySearching && nextEpisodeAutoPlayCountdown == null
            ) {
                {
                    if (!partyBlocksControl()) {
                        cancelNextEpisodeAutoPlay()
                        nextEpisodeFlowIsManual = true
                        nextEpisodeCardDismissed = false
                        showNextEpisodeCard = true
                        playNextEpisode()
                    }
                }
            } else {
                null
            },
            chapters = chapters,
            onChaptersClick = if (chapters.isNotEmpty()) { { openChaptersPanel() } } else null,
            onOpenInExternalPlayer = args.onOpenInExternalPlayer
                ?.takeIf { ExternalPlayerAvailability.canHandOffProvider(activeProviderAddonId) }
                // External players cannot be handed ClearKey keys.
                ?.takeUnless { activeStream?.behaviorHints?.clearKeys != null }
                ?.let { openExternal ->
                {
                    val loadedSubtitles = addonSubtitles
                        .takeIf { it.isNotEmpty() }
                        ?.map { sub ->
                            SubtitleInput(
                                url = sub.url,
                                name = buildString {
                                    if (!sub.addonName.isNullOrBlank()) append("[${sub.addonName}] ")
                                    append(sub.display)
                                },
                                lang = sub.language,
                            )
                        }
                    PlayerStreamsRepository.pauseSearchForPlayback()
                    openExternal(
                        ExternalPlayerPlaybackRequest(
                            sourceUrl = activeSourceUrl,
                            title = title,
                            streamTitle = activeStreamTitle,
                            sourceHeaders = activeSourceHeaders,
                            resumePositionMs = playbackSnapshot.positionMs,
                            durationMs = playbackSnapshot.durationMs.takeIf { it > 0L },
                            playbackSession = playbackSession,
                            subtitles = loadedSubtitles,
                            season = activeSeasonNumber,
                            episode = activeEpisodeNumber,
                            episodeTitle = activeEpisodeTitle,
                        ),
                    )
                }
            },
            onSubmitIntroClick = if (
                isSeries &&
                playerSettingsUiState.introSubmitEnabled &&
                playerSettingsUiState.introDbApiKey.isNotBlank()
            ) {
                { showSubmitIntroModal = true }
            } else {
                null
            },
            onSwitchEngineClick = if (playerController?.playbackEngine != null) {
                { showSwitchEngineConfirm = true }
            } else {
                null
            },
            onStreamInfoClick = { openStreamInfo() },
            parentalWarnings = parentalWarnings,
            showParentalGuide = showParentalGuide,
            onParentalGuideAnimationComplete = { showParentalGuide = false },
            onScrubChange = { positionMs ->
                isScrubbingTimeline = true
                scrubbingPositionMs = positionMs
            },
            onScrubFinished = { positionMs -> finishTimelineSeek(positionMs) },
            horizontalSafePadding = horizontalSafePadding,
            modifier = modifier,
            foldLayout = folded,
            gestureController = gestureController,
            onWake = {
                controlsVisible = true
                controlsActivityTick += 1
            },
        )
    }
    AnimatedVisibility(
        visible = folded && playerControlsLocked && !isInPip,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        FoldLockedControls(
            onUnlock = { unlockPlayerControls() },
            modifier = modifier,
        )
    }
}

internal fun releasePlayerBeforeNavigation(
    releasePlayer: (
        onReleased: () -> Unit,
        onReleaseFailed: (String) -> Unit,
    ) -> Unit,
    navigateBack: () -> Unit,
    onReleaseFailed: (String) -> Unit = {},
) {
    releasePlayer(navigateBack, onReleaseFailed)
}

internal fun releaseRetainedPlayerBeforeNavigation(
    controller: PlayerEngineController?,
    navigateBack: () -> Unit,
    onReleaseFailed: (String) -> Unit = {},
) {
    if (controller == null) {
        navigateBack()
    } else {
        controller.releaseBeforeNavigation(navigateBack, onReleaseFailed)
    }
}

internal fun PlayerScreenRuntime.requestBack() {
    flushWatchProgress()
    val exitingController = playerLifecycleController
    args.onBack { afterRelease, releaseFailed ->
        val releaseAttemptId = playerReleaseSurfaceRetention.begin()
        try {
            releaseRetainedPlayerBeforeNavigation(
                controller = exitingController,
                navigateBack = {
                    if (!playerReleaseSurfaceRetention.finish(releaseAttemptId)) {
                        return@releaseRetainedPlayerBeforeNavigation
                    }
                    if (playerLifecycleController === exitingController) {
                        playerLifecycleController = null
                    }
                    if (playerController === exitingController) {
                        playerController = null
                    }
                    afterRelease()
                },
                onReleaseFailed = { message ->
                    if (!playerReleaseSurfaceRetention.finish(releaseAttemptId)) {
                        return@releaseRetainedPlayerBeforeNavigation
                    }
                    errorMessage = message
                    releaseFailed(message)
                },
            )
        } catch (failure: Throwable) {
            playerReleaseSurfaceRetention.finish(releaseAttemptId)
            throw failure
        }
    }
}

internal fun PlayerScreenRuntime.handlePlayerControlsAction(action: PlayerControlsAction): Boolean {
    playerControlsLog.d { "action=$action ${playerControlLogContext()}" }
    if (NativePartyControlsPolicy.routeAction(action, isPartySynced) == NativePartyControlsPolicy.Route.Party) {
        // In a watch party the runtime runs play/pause/seek (publish, host-only), not the native fallback.
        when (action) {
            PlayerControlsAction.TogglePlayback,
            PlayerControlsAction.KeyboardTogglePlayback -> togglePlayback()
            PlayerControlsAction.SeekBack,
            PlayerControlsAction.KeyboardSeekBack -> seekBy(-10_000L)
            PlayerControlsAction.SeekForward,
            PlayerControlsAction.KeyboardSeekForward -> seekBy(10_000L)
            PlayerControlsAction.DoubleTapSeekBack -> handleDoubleTapSeek(PlayerSeekDirection.Backward)
            PlayerControlsAction.DoubleTapSeekForward -> handleDoubleTapSeek(PlayerSeekDirection.Forward)
            else -> return false
        }
        return true
    }
    when (action) {
        PlayerControlsAction.ToggleChrome -> {
            if (playerControlsLocked) {
                revealLockedOverlay()
            } else {
                controlsVisible = !controlsVisible
            }
        }
        PlayerControlsAction.RevealLockedOverlay -> revealLockedOverlay()
        PlayerControlsAction.Back -> requestBack()
        PlayerControlsAction.RetryPlayback -> retryAfterPlaybackError()
        PlayerControlsAction.SendReport -> sendReportFromNativeErrorPanel()
        PlayerControlsAction.PlayWithoutAudio -> playWithoutAudioAfterError()
        // The regular player keeps the desktop control's existing whole-window fullscreen
        // fallback. Surfaces with their own layout fullscreen (Live TV) may consume this action.
        PlayerControlsAction.ToggleFullscreen -> return false
        PlayerControlsAction.TogglePlayback -> return toggleFromNativeControls()
        PlayerControlsAction.KeyboardTogglePlayback -> return toggleFromNativeControls(revealControls = false)
        PlayerControlsAction.SeekBack -> return seekFromNativeControls(-10_000L)
        PlayerControlsAction.KeyboardSeekBack -> return seekFromNativeControls(-10_000L, revealControls = false)
        PlayerControlsAction.SeekForward -> return seekFromNativeControls(10_000L)
        PlayerControlsAction.KeyboardSeekForward -> return seekFromNativeControls(10_000L, revealControls = false)
        PlayerControlsAction.KeyboardVolumeDown,
        PlayerControlsAction.KeyboardVolumeUp -> {
            return false
        }
        PlayerControlsAction.ResizeMode -> cycleResizeMode()
        PlayerControlsAction.Speed -> cyclePlaybackSpeed()
        PlayerControlsAction.Subtitles -> {
            refreshTracks()
            showSubtitleModal = true
        }
        PlayerControlsAction.Audio -> {
            refreshTracks()
            showAudioModal = true
        }
        PlayerControlsAction.Sources -> {
            prepareSourcesForPlayerControls()
        }
        PlayerControlsAction.Episodes -> {
            prepareEpisodesForPlayerControls()
        }
        PlayerControlsAction.OpenExternalPlayer -> openInExternalPlayer()
        PlayerControlsAction.SubmitIntro -> {
            submitIntroStatusMessage = null
        }
        PlayerControlsAction.LockToggle -> {
            if (playerControlsLocked) unlockPlayerControls() else lockPlayerControls()
        }
        PlayerControlsAction.VideoSettings -> {
            if (isIos) {
                showVideoSettingsModal = true
                controlsVisible = true
            }
        }
        PlayerControlsAction.PictureInPicture -> {
            togglePlayerPictureInPicture()
        }
        PlayerControlsAction.DoubleTapSeekBack -> {
            prepareDoubleTapSeekForNativeFallback(PlayerSeekDirection.Backward)
            return false
        }
        PlayerControlsAction.DoubleTapSeekForward -> {
            prepareDoubleTapSeekForNativeFallback(PlayerSeekDirection.Forward)
            return false
        }
    }
    return true
}

internal fun PlayerScreenRuntime.handlePlayerControlsEvent(type: String, value: Double): Boolean {
    if (type.shouldLogPlayerControlsEvent()) {
        playerControlsLog.d { "event type=$type value=$value ${playerControlLogContext()}" }
    }
    when (type) {
        "cursorActivity" -> {
            if (!playerControlsLocked) {
                controlsVisible = true
                controlsActivityTick += 1
            }
        }
        "hideChrome" -> {
            controlsVisible = false
        }
        "keepChromeVisible" -> {
            controlsVisible = true
            controlsActivityTick += 1
        }
        "setPlaybackState",
        "setPlaybackStateQuiet" -> {
            val play = value >= 0.5
            applyNativePlaybackState(play)
            if (NativePartyControlsPolicy.playbackRequestRefused(requestedPlay = play, resultingShouldPlay = shouldPlay)) {
                playerControlsPlaybackResyncToken += 1
            }
            if (type == "setPlaybackState") {
                controlsVisible = true
            }
        }
        "setPlaybackSpeed" -> {
            // F58: at the live edge a native speed key or hold is swallowed, never handed to the engine.
            if (!liveSpeedAllowed()) return true
            if (!isPartySynced) return false
            selectPlaybackSpeed(value.toFloat())
        }
        "streamInfo" -> refreshStreamInfo()
        "selectChapter" -> {
            selectChapter(value.toInt())
        }
        "reloadSources" -> {
            prepareSourcesForPlayerControls(forceRefresh = true)
        }
        "selectSource" -> {
            val streams = sourceStreamsState.groups.flatMap { it.streams }
            val stream = streams.getOrNull(value.toInt()) ?: return true
            if (requestP2pConsentForPlayerControls(stream = stream, episode = null)) return true
            switchToSource(stream)
            playerControlsCloseModalsToken += 1
        }
        "selectEpisode" -> {
            val episode = playerMetaVideos.getOrNull(value.toInt()) ?: return true
            if (selectDownloadedEpisodeForPlayback(
                    parentMetaId = parentMetaId,
                    episode = episode,
                    onDownloadedEpisodeSelected = { item, video -> switchToDownloadedEpisode(item, video) },
                )
            ) {
                playerControlsCloseModalsToken += 1
            } else {
                requestEpisodeStreamsForPlayerControls(episode)
            }
        }
        "selectEpisodeStream" -> {
            val episode = episodeStreamsPanelState.selectedEpisode ?: return true
            val stream = episodeStreamsRepoState.groups.flatMap { it.streams }.getOrNull(value.toInt()) ?: return true
            if (requestP2pConsentForPlayerControls(stream = stream, episode = episode)) return true
            switchToEpisodeStream(stream, episode)
            playerControlsCloseModalsToken += 1
        }
        "backToEpisodes" -> {
            episodeStreamsPanelState = EpisodeStreamsPanelState()
            PlayerStreamsRepository.clearEpisodeStreams()
        }
        "reloadEpisodeStreams" -> {
            episodeStreamsPanelState.selectedEpisode?.let { requestEpisodeStreamsForPlayerControls(it, forceRefresh = true) }
        }
        "submitIntroSegment" -> {
            submitIntroSegmentType = when (value.toInt()) {
                1 -> "recap"
                2 -> "outro"
                else -> "intro"
            }
            submitIntroStatusMessage = null
        }
        "submitIntroStart" -> {
            val seconds = value.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            submitIntroStartTimeSec = seconds
            submitIntroStartTimeStr = formatPlayerControlsSeconds(seconds)
            submitIntroStatusMessage = null
        }
        "submitIntroEnd" -> {
            val seconds = value.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            submitIntroEndTimeSec = seconds
            submitIntroEndTimeStr = formatPlayerControlsSeconds(seconds)
            submitIntroStatusMessage = null
        }
        "submitIntroCommit" -> submitIntroFromPlayerControls()
        "skipInterval" -> activeSkipInterval?.let { skipInterval(it) }
        "playNextEpisode" -> {
            if (stillWatchingCountdown != null) {
                if (!partyBlocksControl()) onStillWatchingContinue()
            } else if (nextEpisodeInfo?.hasAired == true && !nextEpisodeAutoPlaySearching && nextEpisodeAutoPlayCountdown == null) {
                if (!partyBlocksControl()) playNextEpisode()
            }
        }
        "exitStillWatching" -> exitFromStillWatching()
        "dismissNextEpisode" -> {
            if (stillWatchingCountdown != null) {
                exitFromStillWatching()
            } else {
                cancelNextEpisodeAutoPlay()
                nextEpisodeCardDismissed = true
                showNextEpisodeCard = false
            }
        }
        "enableP2pForPlayerControls" -> enableP2pForPlayerControls()
        "cancelP2pForPlayerControls" -> {
            playerControlsPendingP2pSwitch = null
        }
        "subtitleTab" -> {
            activeSubtitleTab = when (value.toInt()) {
                1 -> SubtitleTab.Addons
                2 -> SubtitleTab.Style
                else -> SubtitleTab.BuiltIn
            }
        }
        "selectBuiltInSubtitleTrack" -> {
            val index = value.toInt()
            val wasCustom = useCustomSubtitles
            playerControlsLog.d {
                "selectBuiltInSubtitleTrack index=$index wasCustom=$wasCustom tracks=${subtitleTracks.size} ${playerControlLogContext()}"
            }
            isUserExplicitSubtitleSelection = true
            preferredSubtitleSelectionApplied = true
            if (index >= 0 && subtitleTracks.none { it.index == index }) {
                playerController?.getSubtitleTracks()?.let { refreshed ->
                    if (refreshed.isNotEmpty()) subtitleTracks = refreshed
                }
            }
            selectedSubtitleIndex = index
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
            persistInternalSubtitlePreference(subtitleTracks.firstOrNull { it.index == index })
            if (wasCustom) {
                playerController?.clearExternalSubtitleAndSelect(index)
            } else {
                playerController?.selectSubtitleTrack(index)
            }
        }
        "selectAudioTrack" -> {
            // The controls webview sends the track id (trackIdValue); map it back
            // to the logical index that selectAudioTrack() expects (falling back to
            // treating the value as an index if no id matches).
            val requestedId = value.toInt()
            val index = audioTracks.firstOrNull { it.id == requestedId.toString() }?.index
                ?: audioTracks.firstOrNull { it.index == requestedId }?.index
                ?: requestedId
            playerControlsLog.d {
                "selectAudioTrack id=$requestedId index=$index tracks=${audioTracks.size} ${playerControlLogContext()}"
            }
            selectedAudioIndex = index
            persistAudioPreference(audioTracks.firstOrNull { it.index == index })
            playerController?.selectAudioTrack(index)
        }
        "selectAddonSubtitle" -> {
            val addon = visibleAddonSubtitles.getOrNull(value.toInt()) ?: return true
            playerControlsLog.d {
                "selectAddonSubtitle index=${value.toInt()} addonId=${addon.id} language=${addon.language} ${playerControlLogContext()}"
            }
            isUserExplicitSubtitleSelection = true
            selectedAddonSubtitleId = addon.selectionKey
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            preferredSubtitleSelectionApplied = true
            persistAddonSubtitlePreference(addon)
            attachSelectedAddonSubtitleWithAutoSync(addon.url)
        }
        "subtitleVisibility" -> playerController?.setSubtitleVisible(value != 0.0)
        "subtitleDelayDelta" -> setSubtitleDelay((subtitleDelayMs + value.toInt()).coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS))
        "subtitleDelayReset" -> setSubtitleDelay(0)
        // F4a: the native Audio panel's delay row (a live channel saves it per channel — setAudioDelay).
        "audioDelayDelta" -> setAudioDelay(audioDelayMs + value.toInt())
        "audioDelayReset" -> setAudioDelay(0)
        "subtitleAutoSyncCapture" -> captureSubtitleAutoSyncTime()
        "subtitleAutoSyncReload" -> loadSubtitleAutoSyncCues(force = true)
        "subtitleAutoSyncCue" -> {
            val cue = playerControlsNearestSubtitleCues().getOrNull(value.toInt()) ?: return true
            applySubtitleAutoSyncCue(cue)
        }
        "subtitleCustomStyleToggle" -> {
            if (isAssSubtitleStyleActive && playerController?.supportsAssStyleCustomization == true) {
                val assStyle = playerSettingsUiState.assSubtitleStyle
                PlayerSettingsRepository.setAssSubtitleStyle(
                    assStyle.copy(appearance = assStyle.appearance.copy(customizeAss = !assStyle.appearance.customizeAss)),
                )
            }
        }
        "subtitleFontSizeDelta" -> {
            updateActiveSubtitleStyle { style ->
                style.copy(fontSizeSp = (style.fontSizeSp + value.toInt()).coerceIn(subtitleFontSizeRangeSp))
            }
        }
        "subtitleOutlineToggle" -> {
            updateActiveSubtitleStyle { style -> style.copy(outlineEnabled = !style.outlineEnabled) }
        }
        "subtitleBoldToggle" -> {
            updateActiveSubtitleStyle { style -> style.copy(bold = !style.bold) }
        }
        "subtitleBottomOffsetDelta" -> {
            updateActiveSubtitleStyle { style ->
                style.copy(bottomOffset = (style.bottomOffset + value.toInt()).coerceIn(0, 200))
            }
        }
        "subtitleTextColor" -> {
            SubtitleColorSwatches.getOrNull(value.toInt())?.let { color ->
                updateActiveSubtitleStyle { style -> style.copy(textColor = color.copy(alpha = style.textColor.alpha)) }
            }
        }
        "subtitleOutlineColor" -> {
            SubtitleColorSwatches.getOrNull(value.toInt())?.let { color ->
                updateActiveSubtitleStyle { style -> style.copy(outlineColor = color) }
            }
        }
        "subtitleBackgroundColor" -> {
            SubtitleColorSwatches.getOrNull(value.toInt())?.let { color ->
                updateActiveSubtitleStyle { style -> style.copy(backgroundColor = color.copy(alpha = style.backgroundColor.alpha)) }
            }
        }
        "subtitleBackgroundOpacity" -> {
            val alpha = (value.toFloat() / 100f).coerceIn(0f, 1f)
            updateActiveSubtitleStyle { style -> style.copy(backgroundColor = style.backgroundColor.copy(alpha = alpha)) }
        }
        "subtitleFontImport" -> {
            subtitleFontImportFailed = false
            subtitleFontImportToken++
        }
        "subtitleFontRemove" -> {
            val fonts = SubtitleFonts.installed()
            fonts.getOrNull(value.toInt() - BuiltInSubtitleFonts.size)?.let { font ->
                SubtitleFonts.remove(font.id)
                subtitleFontsRevision++
                if (subtitleStyle.appearance.fontId == font.id) {
                    PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.copy(appearance = subtitleStyle.appearance.copy(fontId = "default")))
                }
                val assStyle = playerSettingsUiState.assSubtitleStyle
                if (assStyle.appearance.fontId == font.id) {
                    PlayerSettingsRepository.setAssSubtitleStyle(assStyle.copy(appearance = assStyle.appearance.copy(fontId = "default")))
                }
            }
        }
        "subtitleTextOpacity" -> {
            val alpha = (value.toFloat() / 100f).coerceIn(0f, 1f)
            updateActiveSubtitleStyle { style -> style.copy(textColor = style.textColor.copy(alpha = alpha)) }
        }
        "subtitleFont" -> {
            val fonts = BuiltInSubtitleFonts + SubtitleFonts.installed().map { it.id }
            fonts.getOrNull(value.toInt())?.let { id ->
                updateActiveSubtitleStyle { style -> style.copy(appearance = style.appearance.copy(fontId = id)) }
            }
        }
        "subtitleShadowToggle" -> {
            updateActiveSubtitleStyle { style ->
                val appearance = style.appearance
                style.copy(appearance = appearance.copy(shadowEnabled = !appearance.shadowEnabled))
            }
        }
        "subtitleShadowOpacityDelta" -> {
            updateActiveSubtitleStyle { style ->
                val appearance = style.appearance
                style.copy(appearance = appearance.copy(shadowOpacity = (appearance.shadowOpacity + value.toInt()).coerceIn(0, 100)))
            }
        }
        "subtitleShadowSizeDelta" -> {
            updateActiveSubtitleStyle { style ->
                val appearance = style.appearance
                style.copy(appearance = appearance.copy(shadowSize = (appearance.shadowSize + value.toInt()).coerceIn(1, 8)))
            }
        }
        "subtitleStyleReset" -> updateActiveSubtitleStyle(SubtitleStyleState::resetAppearance)
        "subtitleSideMarginDelta" -> updateActiveSubtitleStyle { style ->
            style.copy(
                sideMarginPercent = (style.sideMarginPercent + value.toInt())
                    .coerceIn(0, SubtitleSideMargin.MAX_PERCENT),
            )
        }
        "videoZoomBoth", "videoZoomWidth", "videoZoomHeight", "videoZoomPanX", "videoZoomPanY" -> {
            val axis = when (type) {
                "videoZoomWidth" -> VideoZoomAxis.Width
                "videoZoomHeight" -> VideoZoomAxis.Height
                "videoZoomPanX" -> VideoZoomAxis.PanX
                "videoZoomPanY" -> VideoZoomAxis.PanY
                else -> VideoZoomAxis.Both
            }
            setVideoZoom(VideoZoomPolicy.adjust(videoZoom, axis, value.toInt()))
            announceVideoZoom()
        }
        "videoZoomReset" -> {
            setVideoZoom(VideoZoom.IDENTITY)
            announceVideoZoom()
        }
        "parentalGuideComplete" -> {
            showParentalGuide = false
        }
        else -> return handlePartyControlsEvent(type, value)
    }
    return true
}

private fun PlayerScreenRuntime.updateActiveSubtitleStyle(
    transform: (SubtitleStyleState) -> SubtitleStyleState,
) {
    val updated = transform(activeSubtitleStyle)
    if (isAssSubtitleStyleActive) {
        PlayerSettingsRepository.setAssSubtitleStyle(updated)
    } else {
        PlayerSettingsRepository.setSubtitleStyle(updated)
    }
}

private const val PLAYER_VOLUME_STEP = 0.05f

/**
 * Executes keyboard/gamepad player commands. Registered through [PlayerControllerBridge] while the
 * player is on screen so the desktop key dispatcher and the spatial focus engine can drive playback.
 */
internal fun PlayerScreenRuntime.handlePlayerControllerCommand(command: PlayerCommand): Boolean =
    when (command) {
        PlayerCommand.SeekBack -> seekPlayerBy(-10_000L)
        PlayerCommand.SeekForward -> seekPlayerBy(10_000L)
        PlayerCommand.VolumeUp -> adjustPlayerVolume(PLAYER_VOLUME_STEP)
        PlayerCommand.VolumeDown -> adjustPlayerVolume(-PLAYER_VOLUME_STEP)
        PlayerCommand.TogglePlayback -> {
            // Updates shouldPlay, which drives playWhenReady on every platform.
            toggleFromNativeControls()
            true
        }
        PlayerCommand.ToggleChrome -> {
            controlsVisible = !controlsVisible
            true
        }
        PlayerCommand.Back -> {
            requestBack()
            true
        }
        PlayerCommand.Subtitles -> {
            refreshTracks()
            showSubtitleModal = true
            true
        }
        PlayerCommand.Audio -> {
            refreshTracks()
            showAudioModal = true
            true
        }
        PlayerCommand.Episodes -> {
            prepareEpisodesForPlayerControls()
            true
        }
        PlayerCommand.Sources -> {
            prepareSourcesForPlayerControls()
            true
        }
    }

/** Seeks through the current engine, showing the same +/-10s feedback as the keyboard shortcut. */
private fun PlayerScreenRuntime.seekPlayerBy(offsetMs: Long): Boolean {
    if (isPartySynced) {
        seekBy(offsetMs)
        return true
    }
    val controller = playerController ?: return false
    seekFromNativeControls(offsetMs)
    controller.seekBy(offsetMs)
    return true
}

private fun PlayerScreenRuntime.adjustPlayerVolume(delta: Float): Boolean {
    gestureController?.let { controller ->
        val current = controller.currentVolume()?.fraction ?: 1f
        controller.setVolume((current + delta).coerceIn(0f, 1f))
        return true
    }
    return playerController?.adjustVolumeBy(delta) ?: false
}

private fun PlayerScreenRuntime.requestP2pConsentForPlayerControls(
    stream: StreamItem,
    episode: MetaVideo?,
): Boolean {    val shouldRequestConsent = shouldRequestP2pConsentForPlayerControls(
        isP2pStream = isP2pStream(stream),
        shouldResolveToPlayableStream = DirectDebridPlaybackResolver.shouldResolveToPlayableStream(stream),
        p2pSettingsVisible = P2pSettingsRepository.isVisible,
        p2pEnabled = P2pSettingsRepository.uiState.value.p2pEnabled,
    )
    if (!shouldRequestConsent) return false
    playerControlsPendingP2pSwitch = PendingPlayerP2pSwitch(
        stream = stream,
        episode = episode,
        isAutoPlay = false,
    )
    return true
}

internal fun shouldRequestP2pConsentForPlayerControls(
    isP2pStream: Boolean,
    shouldResolveToPlayableStream: Boolean,
    p2pSettingsVisible: Boolean,
    p2pEnabled: Boolean,
): Boolean =
    isP2pStream &&
        !shouldResolveToPlayableStream &&
        p2pSettingsVisible &&
        !p2pEnabled

private fun PlayerScreenRuntime.enableP2pForPlayerControls() {
    val pending = playerControlsPendingP2pSwitch ?: return
    playerControlsPendingP2pSwitch = null
    P2pSettingsRepository.setP2pEnabled(true)
    val episode = pending.episode
    if (episode != null) {
        switchToP2pEpisodeStream(pending.stream, episode, pending.isAutoPlay)
    } else {
        switchToP2pSourceStream(pending.stream)
    }
    playerControlsCloseModalsToken += 1
}

private fun PlayerScreenRuntime.prepareSourcesForPlayerControls(forceRefresh: Boolean = false) {
    val vid = activeVideoId
    if (vid == null) {
        return
    }
    val requestType = contentType ?: parentMetaType
    PlayerStreamsRepository.loadSources(
        type = requestType,
        videoId = vid,
        season = activeSeasonNumber,
        episode = activeEpisodeNumber,
        forceRefresh = forceRefresh,
    )
}

private fun Color.toCssColorString(): String {
    val redInt = (red * 255f).roundToInt().coerceIn(0, 255)
    val greenInt = (green * 255f).roundToInt().coerceIn(0, 255)
    val blueInt = (blue * 255f).roundToInt().coerceIn(0, 255)
    val alphaValue = alpha.coerceIn(0f, 1f)
    return "rgba($redInt, $greenInt, $blueInt, ${alphaValue.toCssAlphaString()})"
}

private fun Float.toCssAlphaString(): String {
    val rounded = (this * 1000f).roundToInt() / 1000f
    return rounded.toString().trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

private fun PlayerScreenRuntime.prepareEpisodesForPlayerControls() {
    if (!isSeries) return
    if (playerMetaVideos.isEmpty()) {
        scope.launch {
            playerMetaVideos = MetaDetailsRepository.fetch(parentMetaType, parentMetaId)?.videos ?: emptyList()
        }
    }
}

private fun PlayerScreenRuntime.requestEpisodeStreamsForPlayerControls(
    episode: MetaVideo,
    forceRefresh: Boolean = false,
) {
    PlayerStreamsRepository.loadEpisodeStreams(
        type = contentType ?: parentMetaType,
        videoId = episode.id,
        season = episode.season,
        episode = episode.episode,
        forceRefresh = forceRefresh,
    )
    episodeStreamsPanelState = EpisodeStreamsPanelState(showStreams = true, selectedEpisode = episode)
}

private fun PlayerScreenRuntime.submitIntroFromPlayerControls() {
    if (isSubmitIntroSubmitting) return
    val imdbId = activeSubmitIntroImdbId()
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    val start = submitIntroStartTimeSec
    val end = submitIntroEndTimeSec
    if (imdbId.isNullOrBlank() || season == null || episode == null || start == null || end == null || end <= start) {
        submitIntroStatusMessage = "Check the start and end times."
        return
    }
    isSubmitIntroSubmitting = true
    submitIntroStatusMessage = null
    scope.launch {
        val result = SkipIntroRepository.submitIntro(
            imdbId = imdbId,
            season = season,
            episode = episode,
            startSec = start,
            endSec = end,
            segmentType = submitIntroSegmentType,
        )
        isSubmitIntroSubmitting = false
        if (result) {
            submitIntroStartTimeSec = 0.0
            submitIntroEndTimeSec = 0.0
            submitIntroStartTimeStr = "00:00"
            submitIntroEndTimeStr = "00:00"
            submitIntroSegmentType = "intro"
            submitIntroStatusMessage = null
            playerControlsCloseModalsToken += 1
            playerControlsSubmitIntroSuccessToken += 1
        } else {
            submitIntroStatusMessage = "Unable to submit timestamps."
        }
    }
}

private fun PlayerScreenRuntime.activeSubmitIntroContentKey(): String {
    val imdbId = activeSubmitIntroImdbId()?.takeIf { it.isNotBlank() } ?: return ""
    return "$imdbId:$activeSeasonNumber:$activeEpisodeNumber"
}

private fun PlayerScreenRuntime.activeSubmitIntroImdbId(): String? =
    activeVideoId?.split(":")?.firstOrNull()?.takeIf { it.startsWith("tt") }
        ?: parentMetaId.takeIf { it.startsWith("tt") }
        ?: metaUiState.meta?.id?.takeIf { it.startsWith("tt") }

@Composable
private fun skipPromptLabel(type: String?): String =
    when (type?.lowercase()) {
        "intro", "op", "mixed-op" -> stringResource(Res.string.player_skip_intro)
        "movie-credits" -> stringResource(Res.string.player_skip_movie_credits)
        "outro", "ed", "mixed-ed", "credits" -> stringResource(Res.string.player_skip_outro)
        "recap" -> stringResource(Res.string.player_skip_recap)
        else -> stringResource(Res.string.player_skip)
    }

private fun formatPlayerControlsSeconds(seconds: Double): String {
    val totalSeconds = seconds
        .takeIf { it.isFinite() && it >= 0.0 }
        ?.toLong()
        ?: 0L
    val minutes = totalSeconds / 60L
    val remainder = totalSeconds % 60L
    return "${minutes.toString().padStart(2, '0')}:${remainder.toString().padStart(2, '0')}"
}

private fun PlayerScreenRuntime.handlePlayerControlsScrubChange(positionMs: Long) {
    playerControlsLog.d { "scrubChange positionMs=$positionMs ${playerControlLogContext()}" }
    isScrubbingTimeline = true
    scrubbingPositionMs = positionMs
}

internal fun PlayerScreenRuntime.handlePlayerControlsScrubFinished(positionMs: Long) {
    playerControlsLog.d { "scrubFinished positionMs=$positionMs controller=${playerController != null} ${playerControlLogContext()}" }
    finishTimelineSeek(positionMs)
}

private fun PlayerScreenRuntime.playerControlLogContext(): String =
    "video=${activeVideoId ?: "none"} s=${activeSeasonNumber ?: "-"} e=${activeEpisodeNumber ?: "-"} " +
        "pos=${playbackSnapshot.positionMs} duration=${playbackSnapshot.durationMs} " +
        "speed=${playbackSnapshot.playbackSpeed} controller=${playerController != null}"

private fun String.shouldLogPlayerControlsEvent(): Boolean {
    val normalized = lowercase()
    return normalized.contains("audio") ||
        normalized.contains("subtitle") ||
        normalized.contains("speed") ||
        normalized.contains("scrub") ||
        normalized.contains("seek") ||
        normalized.contains("episode") ||
        normalized == "resize" ||
        normalized == "toggle"
}

private fun PlayerScreenRuntime.canOpenExternalPlayer(): Boolean =
    args.onOpenInExternalPlayer != null &&
        !ServerStreams.isServerSourceId(activeProviderAddonId) &&
        // An IPTV link this player already opened is spent: never hand it off (sync 21 review). Direct lane (Stalker
        // included) by content id, the TMDB-matched "xtream-match:" lane by provider id. Same inputs as Mobile.
        ExternalPlayerAvailability.canHandOffPlaying(
            providerAddonId = activeProviderAddonId,
            ownSourceContent = com.nuvio.app.core.contracts.OwnSourcePolicy.isOwnContentId(activeVideoId),
            ownSourceProvider = com.nuvio.app.core.contracts.OwnSourcePolicy.isOwnProviderId(activeProviderAddonId),
        ) &&
        activeStream?.behaviorHints?.clearKeys == null &&
        (!isDesktop || (
            !isPartySynced && activeTorrentInfoHash == null && activeSourceAudioUrl.isNullOrBlank() &&
                activeStream?.serverTarget == null && playerSettingsUiState.canOpenExternally(activeSourceHeaders)
            ))

private fun PlayerScreenRuntime.openInExternalPlayer() {
    val openExternal = args.onOpenInExternalPlayer ?: return
    if (!canOpenExternalPlayer() || externalLaunchJob?.isActive == true) return
    val subtitles = when {
        !isDesktop -> addonSubtitles
        !playerSettingsUiState.externalPlayerForwardSubtitles -> emptyList()
        selectedAddonSubtitle != null -> listOfNotNull(selectedAddonSubtitle)
        else -> addonSubtitles.filter { subtitle ->
            preferredSubtitleTargetsForSettings(playerSettingsUiState).any { language ->
                languageMatchesPreference(subtitle.language, language)
            }
        }
    }.map { sub ->
        SubtitleInput(
            url = sub.url,
            name = buildString {
                if (!sub.addonName.isNullOrBlank()) append("[${sub.addonName}] ")
                append(sub.display)
            },
            lang = sub.language,
        )
    }.ifEmpty { null }
    val request = ExternalPlayerPlaybackRequest(
        sourceUrl = activeSourceUrl,
        title = title,
        streamTitle = activeStreamTitle,
        sourceHeaders = activeSourceHeaders,
        resumePositionMs = playbackSnapshot.positionMs,
        durationMs = playbackSnapshot.durationMs.takeIf { it > 0L },
        playbackSession = playbackSession,
        subtitles = subtitles,
        season = activeSeasonNumber,
        episode = activeEpisodeNumber,
        episodeTitle = activeEpisodeTitle,
    )
    if (!isDesktop) {
        openExternal(request)
        return
    }
    externalLaunchJob = scope.launch {
        val cached = subtitles?.let { SubtitleCacheProvider.cacheForExternalPlayer(it) }
        if (activeSourceUrl != request.sourceUrl || !canOpenExternalPlayer()) return@launch
        val current = request.copy(subtitles = cached, resumePositionMs = playbackSnapshot.positionMs)
        if (openExternal(current)) requestBack()
    }
}

private fun PlayerScreenRuntime.buildPlayerControlFilters(
    groups: List<AddonStreamGroup> = sourceStreamsState.groups,
    allLabel: String,
    selectedFilter: String?,
): List<PlayerControlFilterItem> {
    if (groups.size <= 1) return emptyList()
    return buildList {
        add(PlayerControlFilterItem(id = "", label = allLabel, isSelected = selectedFilter == null))
        groups.distinctBy { it.addonId }.forEach { group ->
            add(
                PlayerControlFilterItem(
                    id = group.addonId,
                    label = group.addonName,
                    isSelected = selectedFilter == group.addonId,
                    isLoading = group.isLoading,
                    hasError = group.error != null,
                ),
            )
        }
    }
}

private fun PlayerScreenRuntime.buildPlayerControlEpisodeStreamFilters(
    allLabel: String,
    selectedFilter: String?,
): List<PlayerControlFilterItem> =
    buildPlayerControlFilters(
        groups = episodeStreamsRepoState.groups,
        allLabel = allLabel,
        selectedFilter = selectedFilter,
    )

@Composable
private fun PlayerScreenRuntime.buildPlayerControlSourceItems(): List<PlayerControlSourceItem> {
    val canResolveDebrid = DebridSettingsRepository.uiState.value.canResolvePlayableLinks
    val streamBadgeState = StreamBadgeSettingsRepository.uiState.value
    val showFileSizeBadges = streamBadgeState.showFileSizeBadges
    val showAddonLogo = streamBadgeState.showAddonLogo
    val badgePlacement = streamBadgeState.badgePlacement.name
    return sourceStreamsState.groups.flatMap { group ->
        group.streams.map { stream -> group.addonId to stream }
    }.mapIndexed { index, (filterId, stream) ->
        PlayerControlSourceItem(
            index = index,
            filterId = filterId,
            label = stream.streamLabel,
            subtitle = stream.streamSubtitle.orEmpty(),
            addonName = stream.addonName,
            addonLogo = stream.addonLogo.orEmpty(),
            showAddonLogo = showAddonLogo,
            isCurrent = isCurrentPlayerControlStream(stream),
            isEnabled = stream.isSelectableForPlayback(canResolveDebrid),
            badges = stream.badges.map {
                PlayerControlSourceBadgeItem(
                    name = it.name,
                    imageURL = it.imageURL,
                    tagColor = it.tagColor,
                    tagStyle = it.tagStyle,
                    borderColor = it.borderColor,
                )
            },
            formattedSize = if (showFileSizeBadges) formatStreamVideoSize(stream.behaviorHints.videoSize) else "",
            badgePlacement = badgePlacement,
        )
    }
}

@Composable
private fun PlayerScreenRuntime.buildPlayerControlEpisodeStreamItems(): List<PlayerControlSourceItem> {
    val canResolveDebrid = DebridSettingsRepository.uiState.value.canResolvePlayableLinks
    val streamBadgeState = StreamBadgeSettingsRepository.uiState.value
    val showFileSizeBadges = streamBadgeState.showFileSizeBadges
    val showAddonLogo = streamBadgeState.showAddonLogo
    val badgePlacement = streamBadgeState.badgePlacement.name
    return episodeStreamsRepoState.groups.flatMap { group ->
        group.streams.map { stream -> group.addonId to stream }
    }.mapIndexed { index, (filterId, stream) ->
        PlayerControlSourceItem(
            index = index,
            filterId = filterId,
            label = stream.streamLabel,
            subtitle = stream.streamSubtitle.orEmpty(),
            addonName = stream.addonName,
            addonLogo = stream.addonLogo.orEmpty(),
            showAddonLogo = showAddonLogo,
            isCurrent = false,
            isEnabled = stream.isSelectableForPlayback(canResolveDebrid),
            badges = stream.badges.map {
                PlayerControlSourceBadgeItem(
                    name = it.name,
                    imageURL = it.imageURL,
                    tagColor = it.tagColor,
                    tagStyle = it.tagStyle,
                    borderColor = it.borderColor,
                )
            },
            formattedSize = if (showFileSizeBadges) formatStreamVideoSize(stream.behaviorHints.videoSize) else "",
            badgePlacement = badgePlacement,
        )
    }
}

@Composable
private fun formatStreamVideoSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return ""
    val gib = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    val sizeLabel = if (gib >= 1.0) {
        val roundedGiB = kotlin.math.round(gib * 10.0) / 10.0
        "$roundedGiB ${stringResource(Res.string.unit_bytes_gb)}"
    } else {
        val mib = bytes.toDouble() / (1024.0 * 1024.0)
        "${kotlin.math.round(mib).toInt()} ${stringResource(Res.string.unit_bytes_mb)}"
    }
    return stringResource(Res.string.streams_size, sizeLabel)
}

private fun PlayerScreenRuntime.isCurrentPlayerControlStream(stream: StreamItem): Boolean {
    val activeKey = activeSourceIdentityKey
    val streamKey = stream.playerSourceIdentityKey()
    if (activeKey != null) {
        return streamKey == activeKey
    }
    val directUrl = stream.playableDirectUrl
    if (directUrl != null && directUrl == activeSourceUrl) return true
    val infoHash = stream.p2pInfoHash
    if (infoHash != null && infoHash == activeTorrentInfoHash) return true
    return false
}

@Composable
private fun PlayerScreenRuntime.buildPlayerControlAddonSubtitleItems(): List<PlayerControlAddonSubtitleItem> =
    visibleAddonSubtitles.mapIndexed { index, subtitle ->
        PlayerControlAddonSubtitleItem(
            index = index,
            id = subtitle.id,
            display = subtitle.display,
            language = subtitle.language,
            languageLabel = languageLabelForCode(subtitle.language),
            addonName = subtitle.addonName.orEmpty(),
            isSelected = subtitle.id == selectedAddonSubtitleId || subtitle.url == selectedAddonSubtitleId,
        )
    }

private data class PlayerControlSubtitleSelection(
    val languages: List<PlayerControlSubtitleLanguageItem>,
    val options: List<PlayerControlSubtitleOptionItem>,
    val selectedLanguageKey: String,
    val selectedOptionId: String,
    val syncState: String,
    val syncStateLabel: String,
)

private fun autoSyncStatusLabel(state: AutoSyncState): StringResource = when (state) {
    AutoSyncState.SYNCED -> Res.string.autosync_status_synced
    AutoSyncState.NOT_NEEDED -> Res.string.autosync_status_not_needed
    AutoSyncState.IN_PROGRESS -> Res.string.autosync_status_in_progress
    AutoSyncState.NO_FIT -> Res.string.autosync_status_no_fit
    AutoSyncState.NO_REFERENCE -> Res.string.autosync_status_no_reference
    AutoSyncState.FAILED -> Res.string.autosync_status_failed
}

@Composable
private fun PlayerScreenRuntime.buildPlayerControlSubtitleSelection(): PlayerControlSubtitleSelection {
    val autoSync by AutoSyncSyncedSubtitle.status.collectAsState()
    val selectedAddon = selectedAddonSubtitle
    val syncState = autoSync?.takeIf { it.url == selectedAddon?.url }?.state
    val syncStateLabel = syncState?.let { stringResource(autoSyncStatusLabel(it)) }.orEmpty()
    var selectedLanguageKey = "__off__"
    var selectedOptionId = ""
    if (selectedAddon != null || selectedSubtitleIndex != -1) {
        selectedLanguageKey = selectedSubtitleLanguageKey(
            subtitleTracks = subtitleTracks,
            selectedSubtitleIndex = selectedSubtitleIndex,
            selectedAddonSubtitle = selectedAddon,
        )
        selectedOptionId = selectedSubtitleOptionId(
            subtitleTracks = subtitleTracks,
            selectedSubtitleIndex = selectedSubtitleIndex,
            selectedAddonSubtitle = selectedAddon,
        ).orEmpty()
    }
    val preferredLanguages = preferredSubtitleTargetsForSettings(playerSettingsUiState)
    val languageItems = buildSubtitleLanguageItems(
        subtitleTracks = subtitleTracks,
        addonSubtitles = visibleAddonSubtitles,
        preferredLanguages = preferredLanguages,
        showOnlyPreferredLanguages = subtitleStyle.showOnlyPreferredLanguages && preferredLanguages.isNotEmpty(),
        selectedLanguageKey = selectedLanguageKey,
    )
    val noneLabel = stringResource(Res.string.compose_player_none)
    val unknownLabel = stringResource(Res.string.subtitle_language_unknown)
    val closedCaptionsLabel = stringResource(Res.string.subtitle_closed_captions)
    val builtInLabel = stringResource(Res.string.compose_player_built_in)
    val addonLabel = stringResource(Res.string.addon_title)
    val forcedLabel = stringResource(Res.string.settings_playback_option_forced)
    val languages = languageItems.map { item ->
        PlayerControlSubtitleLanguageItem(
            key = item.key,
            label = when (item.key) {
                SubtitleOffLanguageKey -> noneLabel
                SubtitleUnknownLanguageKey -> unknownLabel
                SubtitleClosedCaptionsLanguageKey -> closedCaptionsLabel
                else -> languageLabelForCode(item.key)
            },
            count = item.count,
            isSelected = item.key == selectedLanguageKey,
        )
    }
    val options = languageItems.flatMap { language ->
        buildSubtitleSelectionOptions(
            languageKey = language.key,
            subtitleTracks = subtitleTracks,
            addonSubtitles = visibleAddonSubtitles,
        ).map { option ->
            when (option) {
                is SubtitleSelectionOption.BuiltIn -> PlayerControlSubtitleOptionItem(
                    id = option.id,
                    languageKey = language.key,
                    kind = "builtIn",
                    index = option.track.index,
                    sourceLabel = builtInLabel,
                    title = if (ClosedCaptionTracks.isClosedCaption(option.track)) {
                        closedCaptionsLabel // P3
                    } else {
                        localizedTrackDisplayName(
                            option.track.label,
                            option.track.language,
                            option.track.index,
                        )
                    },
                    metadata = forcedLabel.takeIf { option.track.isForced }.orEmpty(),
                    formatBadge = option.track.formatBadge?.label.orEmpty(),
                    isSelected = option.id == selectedOptionId,
                )

                is SubtitleSelectionOption.Addon -> {
                    val title = option.subtitle.title ?: languageLabelForCode(option.subtitle.language)
                    PlayerControlSubtitleOptionItem(
                        id = option.id,
                        languageKey = language.key,
                        kind = "addon",
                        index = visibleAddonSubtitles.indexOf(option.subtitle).coerceAtLeast(0),
                        sourceLabel = option.subtitle.addonName ?: addonLabel,
                        title = title,
                        metadata = (option.subtitle.label ?: option.subtitle.display).takeIf {
                            it.isNotBlank() && it != title
                        }.orEmpty(),
                        formatBadge = option.subtitle.formatBadge?.label.orEmpty(),
                        isSelected = option.id == selectedOptionId,
                        isAutoSynced = option.id == selectedOptionId && syncState == AutoSyncState.SYNCED,
                    )
                }
            }
        }
    }
    return PlayerControlSubtitleSelection(
        languages = languages,
        options = options,
        selectedLanguageKey = selectedLanguageKey,
        selectedOptionId = selectedOptionId,
        syncState = syncState?.name?.lowercase().orEmpty(),
        syncStateLabel = syncStateLabel,
    )
}

private fun PlayerScreenRuntime.buildPlayerControlSubtitleCueItems(): List<PlayerControlSubtitleCueItem> =
    playerControlsNearestSubtitleCues().mapIndexed { index, cue ->
        PlayerControlSubtitleCueItem(
            index = index,
            timeMs = cue.startTimeMs,
            timeLabel = formatPlayerControlsCueTimestamp(cue.startTimeMs),
            text = cue.text,
        )
    }

private fun PlayerScreenRuntime.playerControlsNearestSubtitleCues(): List<SubtitleSyncCue> {
    val capturedPositionMs = subtitleAutoSyncState.capturedPositionMs ?: return emptyList()
    return subtitleAutoSyncState.cues
        .sortedBy { abs(it.startTimeMs - capturedPositionMs) }
        .take(5)
}

private fun formatPlayerControlsCueTimestamp(timeMs: Long): String {
    val totalSeconds = (timeMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "${minutes}:${seconds.toString().padStart(2, '0')}"
}

@Composable
private fun PlayerScreenRuntime.buildPlayerControlEpisodeItems(): List<PlayerControlEpisodeItem> {
    if (playerMetaVideos.isEmpty()) return emptyList()
    val items = mutableListOf<PlayerControlEpisodeItem>()
    // byVideoId is a computed property that regroups every progress entry, so read it once.
    val progressByVideoId = watchProgressUiState.byVideoId
    // Addons can send a season's episodes out of order, so list them in viewing order. Each item
    // keeps its index in playerMetaVideos, which "selectEpisode" uses to find the episode.
    for ((index, video) in playerMetaVideos.numberedEpisodesInViewingOrder()) {
        val episodeVideoId = buildPlaybackVideoId(
            parentMetaId = parentMetaId,
            seasonNumber = video.season,
            episodeNumber = video.episode,
            fallbackVideoId = video.id,
        )
        val isWatched = progressByVideoId[episodeVideoId]?.isEffectivelyCompleted == true ||
            WatchingState.isEpisodeWatched(
                watchedKeys = watchedUiState.watchedKeys,
                metaType = parentMetaType,
                metaId = parentMetaId,
                episode = video,
            )
        items.add(
            PlayerControlEpisodeItem(
                index = index,
                id = video.id,
                title = video.title,
                code = video.playerControlsEpisodeCode(),
                overview = video.overview.orEmpty(),
                thumbnail = video.thumbnail.orEmpty(),
                released = video.released
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::formatReleaseDateForDisplay)
                    .orEmpty(),
                season = video.season?.coerceAtLeast(0) ?: 0,
                episode = video.episode ?: 0,
                isCurrent = video.season == activeSeasonNumber && video.episode == activeEpisodeNumber,
                isWatched = isWatched,
            ),
        )
    }
    return items
}

@Composable
private fun PlayerScreenRuntime.buildPlayerControlSeasonItems(
    episodes: List<PlayerControlEpisodeItem>,
): List<PlayerControlSeasonItem> {
    val availableSeasons = episodes
        .map { it.season }
        .distinct()
        .let { seasons ->
            seasons.filter { it > 0 }.sorted() + seasons.filter { it == 0 }
        }
    val items = mutableListOf<PlayerControlSeasonItem>()
    for (season in availableSeasons) {
        val label = if (season == 0) {
            stringResource(Res.string.episodes_specials)
        } else {
            stringResource(Res.string.episodes_season, season)
        }
        items.add(
            PlayerControlSeasonItem(
                season = season,
                label = label,
                isSelected = activeSeasonNumber == season,
            ),
        )
    }
    return items
}

@Composable
private fun MetaVideo.playerControlsEpisodeCode(): String =
    when {
        season != null && episode != null -> stringResource(Res.string.compose_player_episode_code_full, season, episode)
        episode != null -> stringResource(Res.string.compose_player_episode_code_episode_only, episode)
        else -> ""
    }

@Composable
private fun BoxScope.RenderPlaybackOverlays(
    runtime: PlayerScreenRuntime,
    displayedPositionMs: Long,
    currentGestureFeedback: GestureFeedbackState?,
    p2pInitialLoadingMessage: String?,
    p2pInitialLoadingProgress: Float?,
    showP2pRebufferStats: Boolean,
    p2pRebufferMessage: String?,
    p2pRebufferProgress: Float?,
    suppressOpeningOverlay: Boolean,
    folded: Boolean,
) {
    runtime.run {
        val resumeUi = resumeLoadingUi()
        PlayerPlaybackOverlays(
            playerControlsLocked = playerControlsLocked,
            useLegacyLayout = isDesktop || playerSettingsUiState.useLegacyPlayerLayout,
            lockedOverlayVisible = lockedOverlayVisible && !folded,
            showRemainingTime = showRemainingTime,
            playbackSnapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            metrics = metrics,
            horizontalSafePadding = horizontalSafePadding,
            onUnlock = { unlockPlayerControls() },
            showOpeningOverlay = playerSettingsUiState.showLoadingOverlay &&
                !initialLoadCompleted &&
                errorMessage == null &&
                !suppressOpeningOverlay,
            backdropArtwork = background ?: poster,
            logo = logo,
            title = title,
            onBackWithProgress = { requestBack() },
            startOverLabel = resumeUi.startOverLabel,
            onStartOver = resumeUi.onStartOver,
            openingLoadingMessage = resumeUi.message ?: if (playerSettingsUiState.showPlayerLoadingStatus) {
                p2pInitialLoadingMessage ?: playerLoadingStatusMessage(
                    showStatus = true,
                    controllerReady = playerController != null,
                    snapshot = playbackSnapshot,
                )
            } else null,
            p2pInitialLoadingProgress = p2pInitialLoadingProgress,
            showP2pRebufferStats = showP2pRebufferStats,
            p2pRebufferMessage = p2pRebufferMessage,
            p2pRebufferProgress = p2pRebufferProgress,
            currentGestureFeedback = currentGestureFeedback,
            renderedGestureFeedback = renderedGestureFeedback,
            initialLoadCompleted = initialLoadCompleted,
            pausedOverlayVisible = pausedOverlayVisible,
            activeSkipInterval = activeSkipInterval.takeUnless { isDesktop },
            skipsToPostCredits = activeSkipInterval?.internalSkipAction(skipIntervals, playbackSnapshot.durationMs)?.skipsToPostCredits == true,
            skipIntervalDismissed = skipIntervalDismissed,
            controlsVisible = controlsVisible,
            onSkipInterval = { interval -> skipInterval(interval) },
            onDismissSkipInterval = { skipIntervalDismissed = true },
            sliderEdgePadding = sliderEdgePadding,
            overlayBottomPadding = overlayBottomPadding,
            isSeries = isSeries && !isDesktop,
            nextEpisodeInfo = nextEpisodeInfo,
            showNextEpisodeCard = showNextEpisodeCard && !isDesktop,
            nextEpisodeAutoPlaySearching = nextEpisodeAutoPlaySearching,
            nextEpisodeAutoPlaySourceName = nextEpisodeAutoPlaySourceName,
            nextEpisodeAutoPlayCountdown = nextEpisodeAutoPlayCountdown,
            blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
            onPlayNextEpisode = {
            if (!partyBlocksControl()) {
                // Fork: a user tap supersedes a running auto-advance countdown and takes the manual path.
                cancelNextEpisodeAutoPlay()
                nextEpisodeFlowIsManual = true
                playNextEpisode()
            }
            },
            onDismissNextEpisode = {
                cancelNextEpisodeAutoPlay()
                nextEpisodeCardDismissed = true
                showNextEpisodeCard = false
                nextEpisodeFlowIsManual = false
            },
            // Only where the OS can deliver an alert (Desktop v1 is in-app only, so asking would end in a refusal).
            episodeAlertPrompt = if (isSeries && com.nuvio.app.core.build.AppFeaturePolicy.notificationsEnabled) {
                com.nuvio.app.features.notifications.EpisodeAlertPromptInput(
                    contentType = parentMetaType,
                    contentId = parentMetaId,
                    showTitle = title,
                    nextEpisodeAired = nextEpisodeInfo?.hasAired,
                    atEnd = isAtEpisodeEndForAlertPrompt(),
                )
            } else {
                null
            },
            stillWatchingCountdown = stillWatchingCountdown,
            onContinueStillWatching = { if (!partyBlocksControl()) onStillWatchingContinue() },
            onExitStillWatching = { exitFromStillWatching() },
            errorMessage = errorMessage,
            onPlayWithoutAudio = if (audioOnlyFallbackAvailable) {
                { playWithoutAudioAfterError() }
            } else {
                null
            },
            onDismissError = { requestBack() },
            onRetryError = if (vodStartFailed || liveReconnectFailed || torrentErrorFailed) {
                { retryAfterPlaybackError() }
            } else null,
        )
    }
}

@Composable
private fun PlayerScreenRuntime.RenderPlayerModals(displayedPositionMs: Long) {
    PlayerChaptersPanel(
        visible = showChaptersPanel && chapters.isNotEmpty(),
        chapters = chapters,
        positionMs = displayedPositionMs,
        durationMs = playbackSnapshot.durationMs,
        onChapterSelected = { selectChapter(it) },
        onDismiss = {
            showChaptersPanel = false
            controlsVisible = true
        },
    )
    PlayerScreenModalHosts(
        pendingP2pSwitch = pendingP2pSwitch,
        onPendingP2pSwitchChanged = { pendingP2pSwitch = it },
        onP2pEpisodeStreamSelected = { stream, episode, isAutoPlay ->
            switchToP2pEpisodeStream(stream, episode, isAutoPlay)
        },
        onP2pSourceStreamSelected = { stream -> switchToP2pSourceStream(stream) },
        onNextEpisodeAutoPlaySearchingChanged = { nextEpisodeAutoPlaySearching = it },
        onNextEpisodeAutoPlayCountdownChanged = { nextEpisodeAutoPlayCountdown = it },
        onNextEpisodeAutoPlaySourceNameChanged = { nextEpisodeAutoPlaySourceName = it },
        showAudioModal = showAudioModal,
        audioTracks = serverAudioTracks.ifEmpty { audioTracks },
        selectedAudioIndex = serverAudioTracks.firstOrNull { it.isSelected }?.index ?: selectedAudioIndex,
        onAudioTrackSelected = { index ->
            if (serverAudioTracks.isNotEmpty()) {
                selectServerAudioTrack(index)
            } else {
                selectedAudioIndex = index
                persistAudioPreference(audioTracks.firstOrNull { it.index == index })
                playerController?.selectAudioTrack(index)
            }
            scope.launch {
                kotlinx.coroutines.delay(200)
                showAudioModal = false
            }
        },
        onAudioModalDismissed = { showAudioModal = false },
        showAudioDelay = playerController?.supportsAudioDelay == true,
        supportsAssStyleCustomization = isAssSubtitleStyleActive && playerController?.supportsAssStyleCustomization == true,
        audioDelayMs = audioDelayMs,
        onAudioDelayChanged = { delayMs -> setAudioDelay(delayMs) },
        showAudioAmplification = playerController?.supportsAudioAmplification == true,
        audioAmplificationDb = audioAmplificationDb,
        keepAudioAmplification = playerSettingsUiState.persistAudioAmplification,
        onAudioAmplificationChanged = { db -> setAudioAmplification(db) },
        onKeepAudioAmplificationChanged = { keep -> setKeepAudioAmplification(keep) },
        showCenterMix = centerMixAvailable,
        centerMixLevelDb = centerMixLevelDb,
        onCenterMixLevelChanged = { db -> setCenterMixLevel(db) },
        showNightMode = playerController?.supportsNightMode == true,
        nightMode = playerSettingsUiState.nightMode,
        onNightModeChanged = { mode -> setNightMode(mode) },
        showSubtitleModal = showSubtitleModal,
        subtitleTracks = serverSubtitleTracks.ifEmpty { subtitleTracks },
        selectedSubtitleIndex = if (serverSubtitleTracks.isEmpty()) {
            selectedSubtitleIndex
        } else {
            serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
        },
        addonSubtitles = visibleAddonSubtitles,
        selectedAddonSubtitleId = selectedAddonSubtitleId,
        isLoadingAddonSubtitles = isLoadingAddonSubtitles,
        subtitleStyle = activeSubtitleStyle,
        subtitleDelayMs = subtitleDelayMs,
        selectedAddonSubtitle = selectedAddonSubtitle,
        subtitleAutoSyncState = subtitleAutoSyncState,
        onBuiltInSubtitleTrackSelected = { index ->
            if (serverSubtitleTracks.isNotEmpty() && index >= 0) {
                selectServerSubtitleTrack(index)
            } else {
                val wasCustom = useCustomSubtitles
                isUserExplicitSubtitleSelection = true
                preferredSubtitleSelectionApplied = true
                selectedSubtitleIndex = index
                selectedAddonSubtitleId = null
                useCustomSubtitles = false
                persistInternalSubtitlePreference(subtitleTracks.firstOrNull { it.index == index })
                if (wasCustom) {
                    playerController?.clearExternalSubtitleAndSelect(index)
                } else {
                    playerController?.selectSubtitleTrack(index)
                }
                if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
            }
        },
        onAddonSubtitleSelected = { addon ->
            isUserExplicitSubtitleSelection = true
            selectedAddonSubtitleId = addon.selectionKey
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            preferredSubtitleSelectionApplied = true
            persistAddonSubtitlePreference(addon)
            attachSelectedAddonSubtitleWithAutoSync(addon.url) // AutoSync hook
            if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
        },
        onSubtitleStyleChanged = { style ->
            if (isAssSubtitleStyleActive) {
                PlayerSettingsRepository.setAssSubtitleStyle(style)
            } else {
                PlayerSettingsRepository.setSubtitleStyle(style)
            }
        },
        onSubtitleDelayChanged = { delayMs -> setSubtitleDelay(delayMs) },
        onSubtitleDelayReset = { setSubtitleDelay(0) },
        onAutoSyncCapture = { captureSubtitleAutoSyncTime() },
        onAutoSyncCueSelected = { cue -> applySubtitleAutoSyncCue(cue) },
        onAutoSyncReload = { loadSubtitleAutoSyncCues(force = true) },
        onSubtitleModalDismissed = { showSubtitleModal = false },
        showVideoSettingsModal = showVideoSettingsModal,
        playerSettings = playerSettingsUiState,
        onVideoSettingsChanged = {
            playerController?.configureIosVideoOutput(PlayerSettingsRepository.uiState.value)
        },
        onVideoSettingsModalDismissed = { showVideoSettingsModal = false },
        showSourcesPanel = showSourcesPanel,
        sourceStreamsState = sourceStreamsState,
        contentTitle = title,
        activeEpisodeTitle = activeEpisodeTitle,
        currentStream = PlayerCurrentStream(
            url = activeSourceUrl,
            name = activeStreamTitle,
            description = activeStreamSubtitle,
            addonId = activeProviderAddonId,
            infoHash = activeStream?.p2pInfoHash ?: activeTorrentInfoHash,
            fileIdx = activeStream?.p2pFileIdx ?: activeTorrentFileIdx,
            filename = activeSourceFilename,
        ),
        onSourceFilterSelected = PlayerStreamsRepository::selectSourceFilter,
        onIptvFirstChange = PlayerStreamsRepository::setIptvFirst,
        onSourceStreamSelected = { stream -> switchToSource(stream) },
        onReloadSources = {
            val vid = activeVideoId
            if (vid != null) {
                PlayerStreamsRepository.loadSources(
                    type = contentType ?: parentMetaType,
                    parentMetaId = parentMetaId,
                    videoId = vid,
                    season = activeSeasonNumber,
                    episode = activeEpisodeNumber,
                    forceRefresh = true,
                )
            }
        },
        onSourcesPanelDismissed = {
            showSourcesPanel = false
            PlayerStreamsRepository.stopSourcesLoading()
            controlsVisible = true
        },
        isSeries = isSeries,
        showEpisodesPanel = showEpisodesPanel,
        allEpisodes = playerMetaVideos,
        parentMetaType = parentMetaType,
        parentMetaId = parentMetaId,
        activeSeasonNumber = activeSeasonNumber,
        activeEpisodeNumber = activeEpisodeNumber,
        watchProgressByVideoId = watchProgressUiState.byVideoIdForContent(parentMetaId),
        watchedKeys = watchedUiState.watchedKeys,
        blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
        episodeStreamsPanelState = episodeStreamsPanelState,
        episodeStreamsRepoState = episodeStreamsRepoState,
        onEpisodeSelectedForDownload = { episode ->
            selectDownloadedEpisodeForPlayback(
                parentMetaId = parentMetaId,
                episode = episode,
                onDownloadedEpisodeSelected = { item, video -> switchToDownloadedEpisode(item, video) },
            )
        },
        onEpisodeStreamsRequested = { episode ->
            PlayerStreamsRepository.loadEpisodeStreams(
                type = contentType ?: parentMetaType,
                parentMetaId = parentMetaId,
                videoId = episode.id,
                season = episode.season,
                episode = episode.episode,
            )
            episodeStreamsPanelState = EpisodeStreamsPanelState(showStreams = true, selectedEpisode = episode)
        },
        onEpisodeStreamFilterSelected = PlayerStreamsRepository::selectEpisodeStreamsFilter,
        onEpisodeStreamSelected = { stream, episode -> switchToEpisodeStream(stream, episode) },
        onBackToEpisodes = {
            episodeStreamsPanelState = EpisodeStreamsPanelState()
            PlayerStreamsRepository.clearEpisodeStreams()
        },
        onReloadEpisodeStreams = {
            val episode = episodeStreamsPanelState.selectedEpisode
            if (episode != null) {
                PlayerStreamsRepository.loadEpisodeStreams(
                    type = contentType ?: parentMetaType,
                    parentMetaId = parentMetaId,
                    videoId = episode.id,
                    season = episode.season,
                    episode = episode.episode,
                    forceRefresh = true,
                )
            }
        },
        onEpisodesPanelDismissed = {
            showEpisodesPanel = false
            episodeStreamsPanelState = EpisodeStreamsPanelState()
            PlayerStreamsRepository.clearEpisodeStreams()
            controlsVisible = true
        },
        showSubmitIntroModal = showSubmitIntroModal,
        activeVideoId = activeVideoId,
        metaUiState = metaUiState,
        displayedPositionMs = displayedPositionMs,
        submitIntroSegmentType = submitIntroSegmentType,
        onSubmitIntroSegmentTypeChanged = { submitIntroSegmentType = it },
        submitIntroStartTimeStr = submitIntroStartTimeStr,
        onSubmitIntroStartTimeChanged = { submitIntroStartTimeStr = it },
        submitIntroEndTimeStr = submitIntroEndTimeStr,
        onSubmitIntroEndTimeChanged = { submitIntroEndTimeStr = it },
        onSubmitIntroDismissed = { showSubmitIntroModal = false },
        onSubmitIntroSuccess = {
            submitIntroStartTimeSec = 0.0
            submitIntroEndTimeSec = 0.0
            submitIntroStatusMessage = null
            submitIntroStartTimeStr = "00:00"
            submitIntroEndTimeStr = "00:00"
            submitIntroSegmentType = "intro"
            showSubmitIntroModal = false
        },
    )
    StreamInfoOverlay(
        visible = showStreamInfo,
        addonName = activeProviderName,
        addonLogo = activeAddonLogo,
        streamName = activeStreamTitle,
        streamDescription = activeStreamSubtitle,
        playbackEngine = playerController?.playbackEngine,
        serverPlayback = serverPlaybackSummary(),
        mediaInfo = streamMediaInfo,
        audioTrack = audioTracks.firstOrNull { it.index == selectedAudioIndex },
        subtitleTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }.takeIf { !useCustomSubtitles },
        addonSubtitle = selectedAddonSubtitle.takeIf { useCustomSubtitles },
        onDismiss = { showStreamInfo = false },
    )
    val switchEngineTarget = playerController?.playbackEngine?.switchTarget
    if (switchEngineTarget != null) {
        NuvioStatusModal(
            isVisible = showSwitchEngineConfirm,
            title = stringResource(Res.string.player_engine_switch_title, switchEngineTarget.label),
            message = stringResource(Res.string.player_engine_switch_message),
            confirmText = stringResource(Res.string.action_switch),
            dismissText = stringResource(Res.string.action_cancel),
            onConfirm = {
                showSwitchEngineConfirm = false
                switchPlaybackEngine()
            },
            onDismiss = { showSwitchEngineConfirm = false },
        )
    }
}

/**
 * "Send report" on the native error panel. The desktop panel is a native layer ABOVE Compose, so the Compose
 * modal's button and toast are unreachable there; the outcome is shown in the panel's own button label.
 * A second press while a send is in flight or after an answer is ignored (the rate limit also guards).
 */
internal fun PlayerScreenRuntime.sendReportFromNativeErrorPanel() {
    val forError = errorMessage ?: return
    if (nativeErrorReportFor == forError && nativeErrorReportLabel != null) return
    nativeErrorReportFor = forError
    nativeErrorReportLabel = "…"
    scope.launch {
        val result = try {
            TelemetryAccess.current().sendUserReport(
                ReportCategory.WONT_PLAY,
                ReportSurface.VOD,
                ReportContext(),
            )
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            ReportResult.Failed
        }
        nativeErrorReportLabel = reportResultMessage(result).substringBefore('\n')
    }
}

/** Retry on the error modal / native error panel: a failed VOD start, or an exhausted live reconnect. */
/** "Play anyway without audio" from the error (Compose modal or Desktop's native panel): re-open video-only. */
internal fun PlayerScreenRuntime.playWithoutAudioAfterError() {
    if (!audioOnlyFallbackAvailable) return
    playerController?.playWithoutAudio()
    errorMessage = null
    audioOnlyFallbackAvailable = false
}

internal fun PlayerScreenRuntime.retryAfterPlaybackError() {
    if (torrentErrorFailed) {
        // The viewer's Retry gets a fresh automatic-restart budget (B296).
        torrentRecovery = TorrentErrorRecoveryPolicy.onUserRetry()
        torrentErrorFailed = false
        restartTorrentStreamAt(torrentRetryResume ?: sourceSwapStart())
    } else if (vodStartFailed) {
        vodStartFailed = false
        errorMessage = null
        shouldPlay = true
        vodStartRetryGeneration++
        // No engine yet (the open never produced a controller): remount the surface so Retry reopens it.
        playerController?.retry() ?: run { startOverGeneration += 1 }
    } else if (liveReconnectFailed) {
        liveReconnectFailed = false
        errorMessage = null
        // The viewer's Retry gets fresh, still bounded, budgets: the freeze ladder and the
        // re-mint cap. Without this a Retry after the cap could only replay the dead link
        // and land on an error with no Retry at all.
        credentialRefreshAttempts = 0
        credentialRefreshBaselinePositionMs = 0L
        liveUserRetryGeneration++
        playerController?.retry() ?: run { startOverGeneration += 1 }
    }
}

/** `torrent_start`: closed fields only (outcome, duration, peer counts, whether any bytes came), never a host or hash. */
private fun reportTorrentStart(outcome: String, durationMs: Long, sample: TorrentStartWatch.Sample) {
    runCatching {
        TelemetryAccess.current().emit(
            TorrentStartWatch.EVENT,
            TorrentStartWatch.reportProperties(outcome, durationMs, sample),
        )
    }
}
