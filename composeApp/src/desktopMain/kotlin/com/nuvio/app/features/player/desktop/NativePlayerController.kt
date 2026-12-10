package com.nuvio.app.features.player.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import co.touchlab.kermit.Logger
import com.nuvio.app.core.contracts.PlaybackTrustHosts
import com.nuvio.app.core.telemetry.api.PlaybackEngine
import com.nuvio.app.core.telemetry.api.PlaybackSignal
import com.nuvio.app.core.telemetry.api.TelemetryAccess
import com.nuvio.app.features.player.AudioOnlyFallbackPolicy
import com.nuvio.app.features.player.LivePlaybackStartupPolicy
import com.nuvio.app.features.player.LiveSeekWindow
import com.nuvio.app.features.player.MpvExternalAudio
import com.nuvio.app.features.player.MpvLiveCache
import com.nuvio.app.features.player.PlayerControlAddonSubtitleItem
import com.nuvio.app.features.player.PlayerControlEpisodeItem
import com.nuvio.app.features.player.PlayerControlFilterItem
import com.nuvio.app.features.player.PlayerControlPartyState
import com.nuvio.app.features.player.PlayerControlSeasonItem
import com.nuvio.app.features.player.PlayerControlSourceItem
import com.nuvio.app.features.player.PlayerControlSubtitleCueItem
import com.nuvio.app.features.player.PlayerControlSubtitleLanguageItem
import com.nuvio.app.features.player.PlayerControlSubtitleOptionItem
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.ENGINE_LABEL_LIBMPV
import com.nuvio.app.features.player.PlayerStreamInfo
import com.nuvio.app.features.player.decodePlayerStreamInfo
import com.nuvio.app.features.player.ParentalWarning
import com.nuvio.app.features.player.PlayerControlsAction
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.MpvErrorLog
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerMediaInfo
import com.nuvio.app.features.player.mpvHttpStatusCode
import com.nuvio.app.features.player.mpvMediaInfo
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.AUDIO_DELAY_MAX_MS
import com.nuvio.app.features.player.AUDIO_DELAY_MIN_MS
import com.nuvio.app.features.player.SUBTITLE_DELAY_MAX_MS
import com.nuvio.app.features.player.findPreferredAudioTrackIndex
import com.nuvio.app.features.player.SUBTITLE_DELAY_MIN_MS
import com.nuvio.app.features.player.SubtitleColorSwatches
import com.nuvio.app.features.player.SubtitleFontResolver
import com.nuvio.app.features.player.SubtitleOutlineColorSwatches
import com.nuvio.app.features.player.SubtitleStyleState
import com.nuvio.app.features.player.SubtitleStyleMpvMapping
import com.nuvio.app.features.player.VideoZoom
import com.nuvio.app.features.player.VideoZoomPolicy
import com.nuvio.app.features.player.SubtitleTrack
import com.nuvio.app.features.player.inferForcedSubtitleTrack
import com.nuvio.app.features.player.subtitleFormatBadgeForCodec
import com.nuvio.app.features.player.toStorageHexString
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.awt.Component
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.swing.SwingUtilities
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

internal typealias NativePlayerCreate = (
    NativePlayerHostTarget,
    String,
    Array<String>,
    String,
    Boolean,
    Long,
    String,
    Int,
    Boolean,
    Boolean,
    NativePlayerEventSink,
) -> Long

internal val defaultNativePlayerCreate: NativePlayerCreate = { target, source, headers, lavfOptions, playWhenReady, positionMs,
                                                 controlsPageUrl, decoderPriority, rtxVsr, rtxHdr, sink ->
    NativePlayerBridge.ensureLoaded()
    NativePlayerBridge.create(
        hostViewPtr = target.viewPtr,
        hostX = target.x,
        hostY = target.y,
        hostWidth = target.width,
        hostHeight = target.height,
        needsBoundedChild = target.needsBoundedChild,
        sourceUrl = source,
        headerLines = headers,
        lavfOptions = lavfOptions,
        playWhenReady = playWhenReady,
        initialPositionMs = positionMs,
        controlsPageUrl = controlsPageUrl,
        decoderPriority = decoderPriority,
        nvidiaRtxSuperResolutionEnabled = rtxVsr,
        nvidiaRtxHdrEnabled = rtxHdr,
        eventSink = sink,
    )
}

internal class NativePlayerController(
    private val host: NativePlayerHost,
    private val nativeCreate: NativePlayerCreate = defaultNativePlayerCreate,
    // Lambdas, not bound references: `NativePlayerBridge::seekTo` evaluates the object and runs its
    // static init (loads libplayer_bridge) at CONSTRUCTION, so a controller built with injected fakes
    // still needed the native library — all 23 teardown tests failed after upstream added nativeSeekTo.
    private val nativeDispose: (Long) -> Unit = { handle -> NativePlayerBridge.dispose(handle) },
    private val nativeSeekTo: (Long, Long) -> Unit = { handle, positionMs -> NativePlayerBridge.seekTo(handle, positionMs) },
    // Upstream 8246e4d6d's "play without audio": lambdas (see nativeSeekTo), so a test controller with a fake handle
    // never reaches the native library.
    private val nativeDisableAudio: (Long) -> Unit = { handle -> NativePlayerBridge.selectAudioTrack(handle, -1) },
    private val nativePositionMs: (Long) -> Long = { handle -> NativePlayerBridge.positionMs(handle) },
    // Read at create time. A direct `NativePlayerBridge.controlsPageUrl` initialises the bridge (native
    // library load) inside the create worker, so injected-fake tests never reached nativeCreate.
    private val controlsPageUrl: () -> String = { NativePlayerBridge.controlsPageUrl },
    // Lambda, not a bound reference (see nativeSeekTo): a test controller must not load the native library.
    private val applyTlsVerify: (Boolean) -> Unit =
        if (nativeCreate === defaultNativePlayerCreate) { verify -> NativePlayerBridge.setTlsVerifyForNextCreateSafely(verify) } else { _ -> },
    // Same shape as applyTlsVerify: a test controller must not load the native library.
    private val applyStreamLavfOptions: (String) -> Unit =
        if (nativeCreate === defaultNativePlayerCreate) { options -> NativePlayerBridge.setStreamLavfOptionsForNextCreateSafely(options) } else { _ -> },
    // Extra `loadfile` per-file options for the next create (a split source's separate audio, MpvExternalAudio).
    // Same shape as applyTlsVerify: a test controller must not load the native library.
    private val applyLoadfileOptions: (String) -> Unit =
        if (nativeCreate === defaultNativePlayerCreate) { options -> NativePlayerBridge.setLoadfileOptionsForNextCreateSafely(options) } else { _ -> },
    private val isHostDisplayable: () -> Boolean = { host.isDisplayable },
    private val resolveHostView: () -> NativePlayerHostTarget = { AwtNativeViewResolver.resolveNativePlayerHost(host) },
    private val createWaitTimeoutMs: Long = 5_000L,
    private val releaseTimeoutMs: Long = 10_000L,
    private val onCreateWaitCompleted: () -> Unit = {},
) : PlayerEngineController {
    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val log = Logger.withTag("NativePlayerControls")

        /** Cap on waiting for the previous player's teardown so a hung one cannot block playback. */
        const val TEARDOWN_WAIT_MS = 5_000L

        /** How often the live pause worker refreshes the seekable window shadow. */
        const val LIVE_WINDOW_POLL_MS = 500L

        /** Longest a live pause native call waits for the lock, and a release waits for one in flight. */
        const val LIVE_NATIVE_LOCK_WAIT_MS = 500L

        @Volatile
        var rememberedVolumeLevel: Float = DesktopPlayerVolumeStorage.loadVolumeLevel() ?: 1f

        @Volatile
        var rememberedResizeMode: PlayerResizeMode = PlayerResizeMode.Fit

        @Volatile
        var rememberedVideoZoom: VideoZoom = VideoZoom.IDENTITY
    }

    @Volatile
    private var liveBufferPlan: com.nuvio.app.features.player.LiveBufferPlan? = null

    private data class ReleaseCallback(
        val onReleased: () -> Unit,
        val onFailed: (String) -> Unit,
    )

    private val lifecycleLock = Any()
    private val stateReadLock = Any()
    private var currentNowPlayingTitle: String = ""
    private var currentNowPlayingSubtitle: String = ""
    private var currentArtworkUrl: String = ""

    @Volatile
    private var handle: Long = 0L

    /** Native teardown of the previous player, if one is still running. */
    @Volatile
    private var disposeInFlight: Thread? = null

    @Volatile
    private var pendingSource: PendingSource? = null
    @Volatile
    private var fallbackUserAgentHostToRemember: String? = null
    @Volatile
    private var releaseRequested: Boolean = false
    val isReleasing: Boolean
        get() = releaseRequested
    private val createsInFlight = mutableSetOf<Thread>()
    private var createWaitInFlight: Thread? = null
    private val releaseCallbacks = mutableListOf<ReleaseCallback>()
    private var releaseInFlight: Thread? = null
    private var releaseTimedOut: Boolean = false
    private var terminalReleaseFailure: String? = null
    private var controlsState = PlayerControlsState()
    private var pictureInPictureActive = false
    @Volatile
    private var currentVolumeLevel = rememberedVolumeLevel.coerceDesktopPlayerVolumeLevel()
    private var pendingSubtitleDelayMs: Int? = null
    private var pendingSubtitleStyle: SubtitleStyleState? = null
    private var pendingUseLibass: Boolean = false
    private var lastSentControlsStructureKey: NativeControlsStructureKey? = null
    private var onAction: (PlayerControlsAction) -> Boolean = { false }
    private var onEvent: (String, Double) -> Boolean = { _, _ -> false }
    private var onScrubChange: (Long) -> Boolean = { false }
    private var onScrubFinished: (Long) -> Boolean = { false }
    private fun eventSinkFor(source: PendingSource): NativePlayerEventSink {
        val errorLog = MpvErrorLog()
        return object : NativePlayerEventSink {
            override fun onPlayerEvent(type: String, value: Double) {
                val logLine = errorLog.logLine()
                // The bridges flag any error-level audio log line; only a ClearKey source's is an audio (DRM)
                // failure, and only a re-openable, non-IPTV one offers "Play without audio" (AudioOnlyFallbackPolicy).
                val audioErrorReported = type == "mpvEndFileAudioError"
                val audioFailure = AudioOnlyFallbackPolicy.isAudioFailure(audioErrorReported, source.lavfOptions)
                val offerPlayWithoutAudio = AudioOnlyFallbackPolicy.offerPlayWithoutAudio(
                    audioErrorReported = audioErrorReported,
                    clearKeyOptions = source.lavfOptions,
                    singleUseLink = source.streamLavfOptions != null,
                    iptvSource = source.iptvSource,
                )
                val errorMessage = mpvEndFileEventError(type, value.toInt(), logLine, offerPlayWithoutAudio)?.also { message ->
                    log.w { "mpv_error code=${value.toInt()} source=${source.sourceUrl.toPlaybackLogKey()} message=${message.replace('\n', ' ')}" }
                }
                // An audio-track failure is not a User-Agent rejection: never re-open it with another agent.
                SwingUtilities.invokeLater {
                    if (errorMessage != null) {
                        if (!releaseRequested && pendingSource === source &&
                            (audioFailure || !retryWithOtherUserAgent(source, mpvHttpStatusCode(logLine)))
                        ) {
                            source.onError(errorMessage)
                        }
                    } else {
                        handlePlayerEvent(type, value)
                    }
                }
            }

            override fun onPlayerLog(prefix: String, level: Int, text: String) {
                mpvDiagnosticLogLine(prefix, level, text)?.let { line -> log.w { line } }
                errorLog.onLog(prefix, level, text)
            }
        }
    }

    init {
        host.onBoundsChanged = { updateNativeHostBounds() }
    }

    fun attach(
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
        // libmpv `demuxer-lavf-o` value (ClearKey keys), empty for clear streams.
        lavfOptions: String = "",
        playWhenReady: Boolean,
        initialPositionMs: Long,
        decoderPriority: Int,
        nvidiaRtxSuperResolutionEnabled: Boolean,
        // false = an IPTV panel source (PlaybackTlsPolicy.PermissivePanel): its certificate is not verified, as before.
        tlsVerify: Boolean = true,
        // Non-null = a single-use link's `stream-lavf-o` (LiveLinkReconnectPolicy); null = the bridge's reconnect defaults.
        streamLavfOptions: String? = null,
        nvidiaRtxHdrEnabled: Boolean = false,
        // A split source's separate audio (a YouTube trailer's adaptive audio); null = the source carries its own.
        sourceAudioUrl: String? = null,
        disableAudio: Boolean = false,
        onError: (String?) -> Unit,
    ) {
        val requestedHeaders = DesktopPlaybackUserAgent.openingHeaders(
            url = sourceUrl,
            headers = sourceHeaders,
            iptvSource = isIptvSource(tlsVerify, streamLavfOptions),
            isPanelHost = PlaybackTrustHosts::isPanelHost,
        )
        val fallbackFromHostCache = DesktopPlaybackUserAgent.usesFallbackForHost(sourceUrl, requestedHeaders)
        val sentHeaders = if (fallbackFromHostCache) {
            DesktopPlaybackUserAgent.withFallbackUserAgent(requestedHeaders)
        } else {
            requestedHeaders
        }
        fallbackUserAgentHostToRemember = null
        attachSource(
            PendingSource(
                sourceUrl = sourceUrl,
                headerLines = sentHeaders.toHeaderLines(),
                lavfOptions = lavfOptions,
                requestedHeaders = requestedHeaders,
                fallbackFromHostCache = fallbackFromHostCache,
                userAgentRetried = false,
                playWhenReady = playWhenReady,
                initialPositionMs = initialPositionMs.coerceAtLeast(0L),
                decoderPriority = decoderPriority,
                nvidiaRtxSuperResolutionEnabled = nvidiaRtxSuperResolutionEnabled,
                tlsVerify = tlsVerify,
                streamLavfOptions = streamLavfOptions,
                nvidiaRtxHdrEnabled = nvidiaRtxHdrEnabled,
                audioUrl = sourceAudioUrl,
                disableAudio = disableAudio,
                onError = onError,
            )
        )
    }

    private fun retryWithOtherUserAgent(source: PendingSource, httpStatus: Int?): Boolean {
        val retryHeaders = DesktopPlaybackUserAgent.retryHeaders(
            httpStatus = httpStatus,
            sentHeaders = source.headerLines.toHeaderMap(),
            requestedHeaders = source.requestedHeaders,
            fallbackFromHostCache = source.fallbackFromHostCache,
            alreadyRetried = source.userAgentRetried,
            // Non-null lavf options = a single-use link (LiveLinkReconnectPolicy): never re-opened here.
            singleUseLink = source.streamLavfOptions != null,
            url = source.sourceUrl,
            isPanelHost = PlaybackTrustHosts::isPanelHost,
        ) ?: return false
        if (source.fallbackFromHostCache) {
            DesktopPlaybackUserAgent.forgetFallbackUserAgentHost(source.sourceUrl)
        }
        val positionMs = readState<Long?>(null) { current -> NativePlayerBridge.positionMs(current) }
            ?.takeIf { it > 0L }
            ?: source.initialPositionMs
        log.w {
            "retrying source=${source.sourceUrl.toPlaybackLogKey()} with " +
                "${if (source.fallbackFromHostCache) "browser" else "fallback"} User-Agent after HTTP $httpStatus"
        }
        fallbackUserAgentHostToRemember = source.sourceUrl.takeIf { !source.fallbackFromHostCache }
        attachSource(
            source.copy(
                headerLines = retryHeaders.toHeaderLines(),
                fallbackFromHostCache = false,
                userAgentRetried = true,
                initialPositionMs = positionMs,
            )
        )
        return true
    }

    private fun attachSource(pending: PendingSource) {
        var terminalFailure: String? = null
        val accepted = synchronized(lifecycleLock) {
            when {
                releaseRequested -> false
                terminalReleaseFailure != null -> {
                    terminalFailure = terminalReleaseFailure
                    false
                }
                else -> {
                    pendingSource = pending
                    true
                }
            }
        }
        if (!accepted) {
            terminalFailure?.let { message -> SwingUtilities.invokeLater { pending.onError(message) } }
            return
        }
        log.d {
            "attach requested source=${pending.sourceUrl.toPlaybackLogKey()} headers=${pending.headerLines.size} " +
                "playWhenReady=${pending.playWhenReady} initialPositionMs=${pending.initialPositionMs} " +
                "decoderPriority=${pending.decoderPriority}"
        }
        host.onPeerReady = { attachPending() }
        if (isHostDisplayable()) {
            attachPending()
        }
    }

    private fun attachPending() {
        val pending = pendingSource ?: return
        SwingUtilities.invokeLater {
            val terminalFailure = synchronized(lifecycleLock) { terminalReleaseFailure }
            if (terminalFailure != null) {
                if (!releaseRequested && pendingSource === pending) pending.onError(terminalFailure)
                return@invokeLater
            }
            if (
                releaseRequested ||
                pendingSource !== pending ||
                !isHostDisplayable()
            ) {
                return@invokeLater
            }
            if (deferAttachUntilCreatesComplete()) return@invokeLater
            disposePlayerHandle()
            val teardown = disposeInFlight
            if (teardown == null || !teardown.isAlive) {
                createPlayer(pending)
                return@invokeLater
            }
            // The previous player is still tearing down natively. It owns child windows of this
            // same host, so creating the next one on top of it races its teardown and can leave the
            // new player wedged (controls never resized, playback never starts). Wait for it, but
            // off the EDT, because the teardown itself needs the EDT to keep pumping messages.
            Thread({
                runCatching { teardown.join(TEARDOWN_WAIT_MS) }
                val teardownCompleted = !teardown.isAlive
                SwingUtilities.invokeLater {
                    val terminalFailure = synchronized(lifecycleLock) { terminalReleaseFailure }
                    if (terminalFailure != null) {
                        if (!releaseRequested && pendingSource === pending) pending.onError(terminalFailure)
                        return@invokeLater
                    }
                    if (!releaseRequested && isHostDisplayable() && pendingSource === pending) {
                        if (teardownCompleted) {
                            createPlayer(pending)
                        } else {
                            log.w { "attach aborted because previous native teardown exceeded ${TEARDOWN_WAIT_MS}ms" }
                            if (!releaseRequested && pendingSource === pending) {
                                pending.onError("Previous player is still shutting down. Please try again.")
                            }
                        }
                    }
                }
            }, "nuvio-player-attach").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun deferAttachUntilCreatesComplete(): Boolean = synchronized(lifecycleLock) {
        createsInFlight.removeAll { worker -> !worker.isAlive }
        if (createsInFlight.isEmpty()) return@synchronized false
        if (createWaitInFlight?.isAlive == true) return@synchronized true
        val workers = createsInFlight.toList()
        val pendingAtWaitStart = pendingSource
        val worker = Thread({
            val deadlineNanos = System.nanoTime() + createWaitTimeoutMs * 1_000_000L
            var interrupted = false
            workers.forEach { create ->
                while (create.isAlive) {
                    val remainingNanos = deadlineNanos - System.nanoTime()
                    if (remainingNanos <= 0L) break
                    try {
                        val millis = (remainingNanos / 1_000_000L).coerceAtLeast(1L)
                        create.join(millis)
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
            synchronized(lifecycleLock) {
                if (createWaitInFlight === Thread.currentThread()) createWaitInFlight = null
            }
            runCatching { onCreateWaitCompleted() }
            SwingUtilities.invokeLater {
                if (releaseRequested || !runCatching { isHostDisplayable() }.getOrDefault(false)) {
                    return@invokeLater
                }
                val (current, terminalFailure) = synchronized(lifecycleLock) {
                    createsInFlight.removeAll { create -> !create.isAlive }
                    pendingSource to terminalReleaseFailure
                }
                if (terminalFailure != null) {
                    current?.onError(terminalFailure)
                    return@invokeLater
                }
                val capturedCreatesRemain = workers.any { create -> create.isAlive }
                when {
                    current == null -> Unit
                    !capturedCreatesRemain -> attachPending()
                    current !== pendingAtWaitStart -> attachPending()
                    else -> current.onError("Previous player is still starting. Please try again.")
                }
            }
        }, "nuvio-player-create-wait").apply { isDaemon = true }
        createWaitInFlight = worker
        worker.start()
        true
    }

    private fun createPlayer(pending: PendingSource) {
        val terminalFailure = synchronized(lifecycleLock) { terminalReleaseFailure }
        if (terminalFailure != null) {
            if (!releaseRequested && pendingSource === pending) pending.onError(terminalFailure)
            return
        }
        // Resolving the AWT peer must happen on the EDT; everything after it must not.
        val hostTarget = runCatching { resolveHostView() }
            .getOrElse { error ->
                log.w(error) { "attach failed to resolve host source=${pending.sourceUrl.toPlaybackLogKey()}" }
                if (!releaseRequested && pendingSource === pending) pending.onError(error.message)
                return
            }
        val resolvedSource = if (pending.sourceUrl.startsWith("file:", ignoreCase = true)) {
            runCatching { java.io.File(java.net.URI(pending.sourceUrl)).absolutePath }.getOrElse {
                val stripped = pending.sourceUrl.replaceFirst(Regex("^file:/{1,3}", RegexOption.IGNORE_CASE), "")
                runCatching { java.net.URLDecoder.decode(stripped, "UTF-8") }.getOrDefault(stripped)
            }
        } else {
            pending.sourceUrl
        }

        // Native create blocks until the player's own UI thread finishes initialising, and that
        // thread creates child windows of the AWT host, which needs the EDT to keep pumping
        // messages. Creating on the EDT is therefore the same circular wait that the teardown had:
        // the app stops responding and Windows closes it as "stopped interacting" (Hang 1002).
        // Create off the EDT and come back to it for the parts that touch Swing state.
        val createWorker = Thread({
            try {
                runCatching {
                    applyTlsVerify(pending.tlsVerify)
                    // Set before EVERY create (empty = defaults), so a previous source's value never leaks.
                    applyStreamLavfOptions(pending.streamLavfOptions.orEmpty())
                    // Also before EVERY create: the separate audio rides the loadfile, never a later audio-add.
                    applyLoadfileOptions(
                        MpvExternalAudio.loadOption(pending.audioUrl).orEmpty(),
                    )
                    nativeCreate(
                        hostTarget,
                        resolvedSource,
                        pending.headerLines.toTypedArray(),
                        pending.lavfOptions,
                        pending.playWhenReady,
                        pending.initialPositionMs,
                        controlsPageUrl(),
                        pending.decoderPriority,
                        pending.nvidiaRtxSuperResolutionEnabled,
                        pending.nvidiaRtxHdrEnabled,
                        eventSinkFor(pending),
                    ).also { if (it == 0L) error("Native player did not return a handle.") }
                }.onSuccess { created ->
                    val accepted = synchronized(lifecycleLock) {
                        if (!releaseRequested && terminalReleaseFailure == null && pendingSource === pending) {
                            handle = created
                            if (pending.disableAudio) {
                                runCatching { nativeDisableAudio(created) }
                            }
                            true
                        } else {
                            false
                        }
                    }
                    if (!accepted) {
                        runCatching { nativeDispose(created) }
                            .onFailure { error -> recordTerminalDisposeFailure(error, "superseded create", created) }
                        return@onSuccess
                    }
                    SwingUtilities.invokeLater {
                        val shouldConfigure = synchronized(lifecycleLock) {
                            when {
                                handle != created -> false
                                pendingSource !== pending || !isHostDisplayable() -> {
                                    handle = 0L
                                    lastSentControlsStructureKey = null
                                    startTrackedDisposeLocked(created)
                                    false
                                }
                                else -> true
                            }
                        }
                        if (!shouldConfigure) return@invokeLater
                        log.d {
                            "attach created handle=$created source=${resolvedSource.toPlaybackLogKey()} " +
                                "initialPositionMs=${pending.initialPositionMs}"
                        }
                        // Fork: macOS hosts the player in a bounded child of the window view — size
                        // it to the Canvas now that the handle exists.
                        updateNativeHostBounds()
                        applyRememberedVolume()
                        updateControls(controlsState)
                        setResizeMode(rememberedResizeMode)
                        setVideoZoom(rememberedVideoZoom)
                        setLiveBuffer(liveBufferPlan)
                        if (currentNowPlayingTitle.isNotEmpty() || currentArtworkUrl.isNotEmpty()) {
                            setNowPlayingMetadata(currentNowPlayingTitle, currentNowPlayingSubtitle, currentArtworkUrl)
                        }
                        applyPendingSubtitleSettings()
                    }
                }.onFailure { error ->
                    log.w(error) { "attach failed source=${pending.sourceUrl.toPlaybackLogKey()}" }
                    SwingUtilities.invokeLater {
                        if (!releaseRequested && pendingSource === pending) pending.onError(error.message)
                    }
                }
            } finally {
                synchronized(lifecycleLock) {
                    createsInFlight.remove(Thread.currentThread())
                }
            }
        }, "nuvio-player-create").apply { isDaemon = true }
        var admissionFailure: String? = null
        val admitted = synchronized(lifecycleLock) {
            when {
                releaseRequested || pendingSource !== pending -> false
                terminalReleaseFailure != null -> {
                    admissionFailure = terminalReleaseFailure
                    false
                }
                else -> {
                    createsInFlight += createWorker
                    createWorker.start()
                    true
                }
            }
        }
        if (!admitted) {
            admissionFailure?.let { message ->
                SwingUtilities.invokeLater {
                    if (!releaseRequested && pendingSource === pending) pending.onError(message)
                }
            }
            return
        }
    }

    private fun updateNativeHostBounds() {
        val current = handle.takeIf { it != 0L } ?: return
        if (!host.isDisplayable || DesktopHostOs.current != DesktopHostOs.MACOS) return
        val target = runCatching { AwtNativeViewResolver.resolveNativePlayerHost(host) }.getOrNull() ?: return
        NativePlayerBridge.updateHostBounds(
            current,
            target.x,
            target.y,
            target.width,
            target.height,
        )
    }

    fun setControlCallbacks(
        onAction: (PlayerControlsAction) -> Boolean,
        onEvent: (String, Double) -> Boolean,
        onScrubChange: (Long) -> Boolean,
        onScrubFinished: (Long) -> Boolean,
    ) {
        this.onAction = onAction
        this.onEvent = onEvent
        this.onScrubChange = onScrubChange
        this.onScrubFinished = onScrubFinished
        log.d { "control callbacks attached handle=$handle" }
        host.onCursorActivity = {
            this.onEvent("cursorActivity", 0.0)
        }
    }

    // The embedded controls WebView can lose keyboard focus when the desktop
    // window is reactivated (for example after alt-tab). Re-apply native focus
    // whenever the host window gains focus. Returns the uninstaller; null until
    // the host is inside a window (the ancestor does not exist before first paint).
    fun installWindowFocusForwarding(): (() -> Unit)? {
        val window = SwingUtilities.getWindowAncestor(host) ?: return null
        val listener = object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent) {
                requestKeyboardFocus()
            }
        }
        window.addWindowFocusListener(listener)
        return { window.removeWindowFocusListener(listener) }
    }

    @Synchronized
    fun updateControls(state: PlayerControlsState) {
        host.setControlsVisible(state.controlsVisible)
        val currentHandle = handle
        val current = currentHandle.takeIf { it != 0L } ?: run {
            controlsState = state
            return
        }
        val stateWithVolume = state.copy(
            volumeLevel = resolveDesktopPlayerVolumeLevel(
                requestedLevel = state.volumeLevel,
                currentLevel = currentVolumeLevel,
                rememberedLevel = rememberedVolumeLevel,
            ),
        )
        currentVolumeLevel = stateWithVolume.volumeLevel ?: currentVolumeLevel
        controlsState = stateWithVolume
        val isFullscreen = isDesktopAppFullscreen(SwingUtilities.getWindowAncestor(host))
        val structureKey = NativeControlsStructureKey(
            state = stateWithVolume.nativeControlsStructureKey(),
            isFullscreen = isFullscreen,
            isInPip = DesktopPlayerPictureInPicture.isEnabled,
        )
        if (structureKey == lastSentControlsStructureKey) return
        lastSentControlsStructureKey = structureKey
        log.d {
            "updateControls handle=$current title=${stateWithVolume.title.take(40)} " +
                "pos=${stateWithVolume.positionMs} duration=${stateWithVolume.durationMs} " +
                "speed=${stateWithVolume.playbackSpeedLabel} audioLabel=${stateWithVolume.audioLabel} " +
                "subsLabel=${stateWithVolume.subtitlesLabel} fullscreen=$isFullscreen"
        }
        NativePlayerBridge.updateControls(current, stateWithVolume.toControlsJson(isFullscreen, ::refreshControlsForImage))
    }

    private fun refreshControlsForImage() {
        SwingUtilities.invokeLater {
            if (releaseRequested) return@invokeLater
            lastSentControlsStructureKey = null
            updateControls(controlsState)
        }
    }

    fun onDesktopFullscreenChanged() {
        lastSentControlsStructureKey = null
        updateControls(controlsState)
        requestKeyboardFocus()
    }

    fun reparentSurface(host: Component): Boolean {
        val current = handle.takeIf { it != 0L } ?: return false
        if (!host.isDisplayable) return false
        val pointer = runCatching { AwtNativeViewResolver.resolveNativeViewPointer(host) }
            .onFailure { error -> log.w(error) { "failed to resolve PiP native host ${host.javaClass.name}" } }
            .getOrNull() ?: return false
        return NativePlayerBridge.reparentSurface(current, pointer)
    }

    fun layoutNativeSubviews() {
        val current = handle.takeIf { it != 0L } ?: return
        NativePlayerBridge.layoutNativeSubviews(current)
    }

    fun requestKeyboardFocus() {
        SwingUtilities.invokeLater {
            val current = handle.takeIf { it != 0L } ?: return@invokeLater
            if (DesktopPlayerPictureInPicture.isEnabled) {
                DesktopPlayerPictureInPicture.pipWindow?.videoHolderPanel?.requestFocusInWindow()
                NativePlayerBridge.requestFocus(current)
                return@invokeLater
            }
            if (!isHostDisplayable()) return@invokeLater
            host.requestFocusInWindow()
            NativePlayerBridge.requestFocus(current)
        }
    }

    fun setNowPlayingMetadata(title: String?, subtitle: String?, artworkUrl: String?) {
        if (DesktopHostOs.current != DesktopHostOs.MACOS) return
        currentNowPlayingTitle = title.orEmpty()
        currentNowPlayingSubtitle = subtitle.orEmpty()
        currentArtworkUrl = artworkUrl.orEmpty()
        handle.takeIf { it != 0L }?.let { current ->
            NativePlayerBridge.setNowPlayingMetadata(
                current,
                currentNowPlayingTitle,
                currentNowPlayingSubtitle,
                currentArtworkUrl,
            )
        }
    }

    fun isPausedForMediaControls(): Boolean = readState(true) { current ->
        NativePlayerBridge.isPaused(current) || NativePlayerBridge.isEnded(current)
    }

    fun dispatchMediaPlayback(play: Boolean?) {
        SwingUtilities.invokeLater {
            if (handle == 0L || releaseRequested) return@invokeLater
            val paused = runCatching { NativePlayerBridge.isPaused(handle) }.getOrDefault(true)
            if (play == null || play == paused) {
                handlePlayerEvent("keyboardToggle", 0.0)
            }
        }
    }

    @Synchronized
    fun setResizeMode(mode: PlayerResizeMode) {
        rememberedResizeMode = mode
        applyResizeMode()
    }

    @Synchronized
    fun setPictureInPictureActive(active: Boolean) {
        pictureInPictureActive = active
        applyResizeMode()
    }

    private fun applyResizeMode() {
        val mode = desktopEffectiveResizeMode(rememberedResizeMode, pictureInPictureActive)
        handle.takeIf { it != 0L }?.let { current ->
            NativePlayerBridge.setResizeMode(
                handle = current,
                mode = when (mode) {
                    PlayerResizeMode.Fit -> 0
                    PlayerResizeMode.Fill -> 1
                    PlayerResizeMode.Zoom -> 2
                    PlayerResizeMode.Stretch -> 3
                },
            )
        }
    }

    /** F36: video-scale-x/y + video-pan-x/y (VideoZoomPolicy). No effect under Stretch (keepaspect=no). */
    fun setVideoZoom(zoom: VideoZoom) {
        rememberedVideoZoom = zoom
        handle.takeIf { it != 0L }?.let { current ->
            NativePlayerBridge.setStringPropertiesSafely(current, VideoZoomPolicy.mpvProperties(zoom))
        }
    }

    /** F13: cache cap + rebuffer cushion for a live channel; null leaves the bridge defaults. */
    fun setLiveBuffer(plan: com.nuvio.app.features.player.LiveBufferPlan?) {
        liveBufferPlan = plan
        if (plan == null) return
        handle.takeIf { it != 0L }?.let { current ->
            NativePlayerBridge.setStringPropertiesSafely(
                current,
                com.nuvio.app.features.player.LiveBufferPolicy.mpvProperties(plan),
            )
        }
    }

    // --- Live pause / rewind: mpv's own demuxer back buffer ---------------------------------------------------------
    // No disk buffer on desktop: the past of a live stream is whatever mpv's demuxer keeps behind the playhead, so a
    // pause raises `demuxer-max-bytes` / `cache-secs` (read-ahead) and a rewind reads `demuxer-cache-state`. ALL of
    // that mpv traffic runs on ONE daemon thread, never the UI thread: the budget is queued, and the seekable window
    // is a shadow refreshed there and read lock-free by [liveSeekWindow].

    private val liveStateLock = Any()
    private val liveNativeLock = ReentrantLock()
    private var liveWorker: ScheduledExecutorService? = null
    private var liveWindowPoll: ScheduledFuture<*>? = null

    @Volatile
    private var liveWindowShadow: LiveSeekWindow? = null

    override val supportsLiveBackBuffer: Boolean get() = true

    override fun setLiveCacheBudget(maxBytes: Long, maxBackBytes: Long, cacheSecs: Long) {
        val properties = MpvLiveCache.properties(maxBytes, maxBackBytes, cacheSecs)
        val worker = ensureLiveWorker() ?: return
        worker.execute {
            withLiveHandle { current -> NativePlayerBridge.setStringPropertiesSafely(current, properties) }
            log.d { "live cache budget fwd=$maxBytes back=$maxBackBytes secs=$cacheSecs" }
        }
        startLiveWindowPolling(worker)
    }

    override fun liveSeekWindow(): LiveSeekWindow? {
        ensureLiveWorker()?.let(::startLiveWindowPolling)
        return liveWindowShadow
    }

    private fun ensureLiveWorker(): ScheduledExecutorService? = synchronized(liveStateLock) {
        if (releaseRequested) return null
        liveWorker ?: Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "nuvio-live-pause").apply { isDaemon = true }
        }.also { liveWorker = it }
    }

    private fun startLiveWindowPolling(worker: ScheduledExecutorService) = synchronized(liveStateLock) {
        if (liveWindowPoll != null || liveWorker !== worker) return@synchronized
        liveWindowPoll = worker.scheduleWithFixedDelay(::refreshLiveWindow, 0L, LIVE_WINDOW_POLL_MS, TimeUnit.MILLISECONDS)
    }

    /**
     * Video display size for [snapshot], read on this same worker (never the UI thread: up to four blocking
     * `mpv_get_property` calls under mpv's core lock) and served from the shadow. The worker is created on demand
     * for VOD too; [stopLiveWindow] tears it down with the handle.
     */
    private val videoSizeShadow = MpvVideoSizeShadow(read = {
        var size: IntSize? = null
        withLiveHandle { current ->
            size = desktopMpvVideoSize { name -> NativePlayerBridge.stringProperty(current, name) }
        }
        size
    })

    private fun cachedVideoSize(): IntSize = videoSizeShadow.current { refresh ->
        (ensureLiveWorker() ?: throw RejectedExecutionException("player released")).execute(refresh)
    }

    /**
     * Decode-health facts (telemetry only) for [snapshot], read on the same worker and served from the shadow,
     * like [videoSizeShadow]: no blocking mpv read on the UI thread.
     */
    private val decodeHealthShadow = MpvDecodeHealthShadow(property = { name ->
        var value = ""
        withLiveHandle { current -> value = NativePlayerBridge.stringProperty(current, name) }
        value
    })

    private fun cachedDecodeHealth(): MpvDecodeHealthShadow.Facts = decodeHealthShadow.current { refresh ->
        (ensureLiveWorker() ?: throw RejectedExecutionException("player released")).execute(refresh)
    }

    private fun refreshLiveWindow() {
        withLiveHandle { current ->
            val state = NativePlayerBridge.stringProperty(current, "demuxer-cache-state")
            val positionMs = NativePlayerBridge.positionMs(current)
            liveWindowShadow = MpvLiveCache.window(MpvLiveCache.parseSeekableRanges(state), positionMs)
        }
    }

    /**
     * Runs [block] with the native handle on the live worker, holding [liveNativeLock] so a release can wait out a
     * call already in flight ([stopLiveWindow]). Skipped when the player is going away or the lock is busy.
     */
    private inline fun withLiveHandle(block: (Long) -> Unit) {
        if (!liveNativeLock.tryLock(LIVE_NATIVE_LOCK_WAIT_MS, TimeUnit.MILLISECONDS)) return
        try {
            val current = handle
            if (releaseRequested || current == 0L) return
            runCatching { block(current) }.onFailure { error -> log.d(error) { "live pause native call failed" } }
        } finally {
            liveNativeLock.unlock()
        }
    }

    /** Stops the worker and waits (bounded) for a native call it already started: called before the handle is torn down. */
    private fun stopLiveWindow() {
        val worker = synchronized(liveStateLock) {
            liveWindowPoll?.cancel(false)
            liveWindowPoll = null
            liveWorker.also { liveWorker = null }
        }
        liveWindowShadow = null
        videoSizeShadow.reset()
        decodeHealthShadow.reset()
        worker?.shutdownNow()
        if (liveNativeLock.tryLock(LIVE_NATIVE_LOCK_WAIT_MS, TimeUnit.MILLISECONDS)) liveNativeLock.unlock()
    }

    private fun handlePlayerEvent(type: String, value: Double) {
        if (type.shouldLogNativeControlEvent()) {
            log.d { "event received handle=$handle type=$type value=$value" }
        }
        when (type) {
            "cursorActivity" -> host.noteCursorActivity()
            "scrubChange" -> {
                val handled = onScrubChange(value.toLong())
                log.d { "scrubChange positionMs=${value.toLong()} handled=$handled handle=$handle" }
                if (!handled) {
                    updateLocalProgress(value.toLong())
                }
            }
            "scrubFinish" -> {
                val scrubHandled = onScrubFinished(value.toLong())
                log.d { "scrubFinish positionMs=${value.toLong()} handled=$scrubHandled handle=$handle" }
                if (!scrubHandled) {
                    seekTo(value.toLong())
                }
            }
            "toggleFullscreen" -> {
                if (onEvent(type, value)) return
                // Fork: a screen that owns fullscreen (Live TV's docked/fullscreen modes) handles it
                // first; otherwise upstream's picture-in-picture toggle, else app fullscreen.
                val handled = onAction(PlayerControlsAction.ToggleFullscreen)
                log.d { "action delegated action=${PlayerControlsAction.ToggleFullscreen} handled=$handled handle=$handle" }
                if (!handled) {
                    if (DesktopPlayerPictureInPicture.isEnabled) {
                        DesktopPlayerPictureInPicture.toggle()
                    } else {
                        toggleDesktopAppFullscreen(SwingUtilities.getWindowAncestor(host))
                        onDesktopFullscreenChanged()
                    }
                }
            }
            "dragWindow" -> NativePlayerBridge.beginWindowDrag(handle)
            "volumeChange" -> setFallbackVolume(value.toFloat())
            "volumeChangeTemporary" -> setTemporaryVolume(value.toFloat())
            "setPlaybackSpeed" -> {
                if (onEvent(type, value)) return
                setPlaybackSpeed(value.toFloat())
            }
            else -> {
                val eventHandled = onEvent(type, value)
                if (type.shouldLogNativeControlEvent()) {
                    log.d { "event delegated type=$type handled=$eventHandled handle=$handle" }
                }
                if (eventHandled) return
                val action = type.toPlayerControlsAction()
                if (action == null) return
                val actionHandled = onAction(action)
                log.d { "action delegated action=$action handled=$actionHandled handle=$handle" }
                if (!actionHandled) {
                    handleFallbackAction(action)
                }
            }
        }
    }

    @Synchronized
    private fun updateLocalProgress(positionMs: Long) {
        controlsState = controlsState.copy(positionMs = positionMs)
        updateControls(controlsState)
    }

    private fun handleFallbackAction(action: PlayerControlsAction) {
        log.d { "fallback action=$action handle=$handle" }
        when (action) {
            PlayerControlsAction.TogglePlayback,
            PlayerControlsAction.KeyboardTogglePlayback -> {
                val current = handle
                if (current == 0L) return
                val isEnded = NativePlayerBridge.isEnded(current)
                val isPaused = NativePlayerBridge.isPaused(current)
                if (isEnded) {
                    NativePlayerBridge.seekTo(current, 0L)
                    NativePlayerBridge.setPaused(current, false)
                } else {
                    NativePlayerBridge.setPaused(current, !isPaused)
                }
            }
            PlayerControlsAction.SeekBack,
            PlayerControlsAction.KeyboardSeekBack -> fallbackSeekBy(-10_000L)
            PlayerControlsAction.SeekForward,
            PlayerControlsAction.KeyboardSeekForward -> fallbackSeekBy(10_000L)
            PlayerControlsAction.KeyboardVolumeDown -> adjustFallbackVolume(-10f)
            PlayerControlsAction.KeyboardVolumeUp -> adjustFallbackVolume(10f)
            PlayerControlsAction.PictureInPicture -> togglePictureInPictureFromShortcut()
            PlayerControlsAction.Speed -> cycleFallbackSpeed()
            else -> Unit
        }
    }

    fun togglePictureInPictureFromShortcut() {
        DesktopPlayerPictureInPicture.toggle()
    }

    override fun adjustVolumeBy(deltaFraction: Float): Boolean {
        adjustFallbackVolume(deltaFraction * 100f)
        return true
    }

    @Synchronized
    private fun adjustFallbackVolume(delta: Float) {
        val current = handle
        if (current != 0L) {
            val currentLevel = resolveDesktopPlayerVolumeLevel(
                requestedLevel = null,
                currentLevel = currentVolumeLevel,
                rememberedLevel = rememberedVolumeLevel,
            )
            val nextLevel = (currentLevel + (delta / 100f)).coerceDesktopPlayerVolumeLevel()
            setFallbackVolume(nextLevel)
        }
    }

    @Synchronized
    private fun setFallbackVolume(level: Float) {
        val current = handle
        if (current != 0L) {
            val nextLevel = level.coerceDesktopPlayerVolumeLevel()
            rememberedVolumeLevel = nextLevel
            currentVolumeLevel = nextLevel
            DesktopPlayerVolumeStorage.saveVolumeLevel(nextLevel)
            NativePlayerBridge.setVolume(current, nextLevel)
            controlsState = controlsState.copy(volumeLevel = nextLevel)
            updateControls(controlsState)
        }
    }

    @Synchronized
    private fun setTemporaryVolume(level: Float) {
        val current = handle
        if (current != 0L) {
            val nextLevel = level.coerceDesktopPlayerVolumeLevel()
            currentVolumeLevel = nextLevel
            NativePlayerBridge.setVolume(current, nextLevel)
            controlsState = controlsState.copy(volumeLevel = nextLevel)
            updateControls(controlsState)
        }
    }

    @Synchronized
    private fun applyRememberedVolume() {
        val current = handle
        if (current == 0L) return
        val level = rememberedVolumeLevel.coerceDesktopPlayerVolumeLevel()
        currentVolumeLevel = level
        NativePlayerBridge.setVolume(current, level)
        controlsState = controlsState.copy(volumeLevel = level)
        log.d { "applied remembered volume level=$level handle=$current" }
    }

    private fun fallbackSeekBy(offsetMs: Long) {
        val current = handle
        if (current != 0L) {
            NativePlayerBridge.seekBy(current, offsetMs)
        }
    }

    private fun cycleFallbackSpeed() {
        val current = handle
        if (current == 0L) return
        val speeds = listOf(1f, 1.25f, 1.5f, 2f)
        val currentSpeed = NativePlayerBridge.speed(current)
        val next = speeds.firstOrNull { it > currentSpeed + 0.01f } ?: speeds.first()
        NativePlayerBridge.setSpeed(current, next)
    }

    fun snapshot(): PlayerPlaybackSnapshot = readState(PlayerPlaybackSnapshot(isLoading = true)) { current ->
        val isLoading = NativePlayerBridge.isLoading(current)
        val isEnded = NativePlayerBridge.isEnded(current)
        // -1 means the track carries no picture; see NativePlayerBridge.videoFrameTicks.
        val videoTicks = NativePlayerBridge.videoFrameTicks(current)
        // Packed 32/32; see NativePlayerBridge.voFrameStats.
        val voFrameStats = NativePlayerBridge.voFrameStats(current)
        // Cached off the UI thread: no blocking mpv read here (see videoSizeShadow).
        val videoSize = cachedVideoSize()
        fallbackUserAgentHostToRemember?.let { url ->
            if (!isLoading && videoSize.width > 0) {
                fallbackUserAgentHostToRemember = null
                DesktopPlaybackUserAgent.rememberFallbackUserAgentHost(url)
            }
        }
        PlayerPlaybackSnapshot(
            isLoading = isLoading,
            isPlaying = !NativePlayerBridge.isPaused(current) && !isLoading && !isEnded,
            isEnded = isEnded,
            durationMs = NativePlayerBridge.durationMs(current),
            positionMs = NativePlayerBridge.positionMs(current),
            bufferedPositionMs = NativePlayerBridge.bufferedPositionMs(current),
            playbackSpeed = NativePlayerBridge.speed(current),
            videoProgressTicks = videoTicks.coerceAtLeast(0L),
            hasVideoTrack = videoTicks >= 0L,
            voDroppedFrameCount = voFrameStats ushr 32,
            voDelayedFrameCount = voFrameStats and 0xFFFF_FFFFL,
            videoWidth = videoSize.width,
            videoHeight = videoSize.height,
            decodeHealth = decodeHealthShadow.signals(cachedDecodeHealth(), voFrameStats ushr 32),
        )
    }

    /**
     * [snapshot] with the native END_FILE folded in for a live channel (see [MpvEndFileReason]).
     * Read separately so a bridge library built before `endFileReason` existed still polls.
     */
    fun liveAwareSnapshot(isLiveStream: Boolean): PlayerPlaybackSnapshot {
        val raw = snapshot()
        if (!isLiveStream) return raw
        val reason = readState(MpvEndFileReason.NONE) { current -> NativePlayerBridge.endFileReason(current) }
        return MpvEndFileReason.applyTo(raw, reason, isLiveStream)
    }

    /** mpv ended a FILM's open with an error (see [LivePlaybackStartupPolicy.vodOpenFailed]); read separately like [liveAwareSnapshot]. */
    fun vodOpenFailed(snapshot: PlayerPlaybackSnapshot, isLiveStream: Boolean): Boolean {
        if (isLiveStream) return false
        if (handle == 0L) return false
        val reason = readState(MpvEndFileReason.NONE) { current -> NativePlayerBridge.endFileReason(current) }
        return LivePlaybackStartupPolicy.vodOpenFailed(snapshot, MpvEndFileReason.name(reason), isLiveStream)
    }

    /**
     * Every native state read holds [stateReadLock] (they now run off the UI thread), so a teardown can wait out a
     * read already in flight ([awaitStateReads]) before the handle is freed.
     */
    private inline fun <T> readState(fallback: T, read: (Long) -> T): T = synchronized(stateReadLock) {
        val current = handle
        if (current == 0L) fallback else runCatching { read(current) }.getOrDefault(fallback)
    }

    private fun awaitStateReads() = synchronized(stateReadLock) {}

    fun releaseBeforeNavigation(onReleased: () -> Unit) {
        releaseBeforeNavigation(onReleased, onReleaseFailed = {})
    }

    override fun releaseBeforeNavigation(
        onReleased: () -> Unit,
        onReleaseFailed: (String) -> Unit,
    ) {
        synchronized(lifecycleLock) {
            releaseRequested = true
        }
        host.resetCursorVisibility()
        invalidateForRelease()
        stopLiveWindow()
        val callback = ReleaseCallback(onReleased, onReleaseFailed)
        var shouldStart = false
        var immediateFailure: String? = null
        val worker = synchronized(lifecycleLock) {
            val active = releaseInFlight?.takeIf { it.isAlive }
            when {
                terminalReleaseFailure != null -> {
                    immediateFailure = terminalReleaseFailure
                    active ?: Thread.currentThread()
                }
                active != null && releaseTimedOut -> {
                    immediateFailure = "Native player is still shutting down. Please retry or quit Nuvio."
                    active
                }
                else -> {
                    releaseCallbacks += callback
                    active ?: Thread({
                    awaitThreadCompletion(disposeInFlight, "native teardown")
                    awaitInFlightCreates()
                    // A create worker publishes/configures its result on the EDT before leaving
                    // createsInFlight. Release must drain those already-queued callbacks before
                    // taking the final disposal snapshot: a stale publication can reject its
                    // handle and start a tracked disposal after the create thread has exited.
                    awaitSwingCallbacksQueuedByCreates()
                    awaitThreadCompletion(disposeInFlight, "native teardown queued by create")
                    var failureMessage = synchronized(lifecycleLock) { terminalReleaseFailure }
                    val current = if (failureMessage == null) detachPlayerHandle() else 0L
                    if (current != 0L) {
                        log.d { "pre-navigation dispose started handle=$current" }
                        awaitStateReads()
                        timedNativeDispose(current)
                            .onSuccess { log.d { "pre-navigation dispose completed handle=$current" } }
                            .onFailure { error ->
                                failureMessage = "Native player shutdown failed. Quit Nuvio before removing the player."
                                log.w(error) { "pre-navigation dispose failed handle=$current" }
                            }
                    }
                    val callbacks = synchronized(lifecycleLock) {
                        releaseInFlight = null
                        releaseTimedOut = false
                        if (failureMessage != null) terminalReleaseFailure = failureMessage
                        releaseCallbacks.toList().also { releaseCallbacks.clear() }
                    }
                    SwingUtilities.invokeLater {
                        callbacks.forEach { pending ->
                            val invoke = if (failureMessage == null) {
                                { pending.onReleased() }
                            } else {
                                { pending.onFailed(failureMessage) }
                            }
                            runCatching(invoke)
                                .onFailure { error -> log.w(error) { "release callback failed" } }
                        }
                    }
                }, "nuvio-player-release").apply {
                    isDaemon = true
                    releaseInFlight = this
                    releaseTimedOut = false
                    shouldStart = true
                }
            }
        }
        }
        if (immediateFailure != null) {
            SwingUtilities.invokeLater {
                runCatching { callback.onFailed(immediateFailure) }
                    .onFailure { error -> log.w(error) { "immediate release failure callback failed" } }
            }
            return
        }
        if (shouldStart) {
            worker.start()
            startReleaseWatchdog(worker)
        }
    }

    /**
     * [nativeDispose] with its duration counted as `teardown:libmpv:<clean|slow|failed>` (telemetry). The count is a
     * `session_health` key, never an event; a teardown that never returns is counted by the release watchdog.
     */
    private fun timedNativeDispose(current: Long): Result<Unit> {
        val startedNs = System.nanoTime()
        val result = runCatching { nativeDispose(current) }
        runCatching {
            TelemetryAccess.current().recordPlayback(
                PlaybackSignal.Teardown(PlaybackEngine.LIBMPV, (System.nanoTime() - startedNs) / 1_000_000L, failed = result.isFailure),
            )
        }
        return result
    }

    private fun startReleaseWatchdog(worker: Thread) {
        Thread({
            try {
                Thread.sleep(releaseTimeoutMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return@Thread
            }
            val callbacks = synchronized(lifecycleLock) {
                if (releaseInFlight !== worker || !worker.isAlive) return@synchronized emptyList()
                releaseTimedOut = true
                releaseCallbacks.toList().also { releaseCallbacks.clear() }
            }
            if (callbacks.isEmpty()) return@Thread
            // A teardown that outlives its deadline is failed for the viewer even if it finishes later (which counts again as slow).
            runCatching {
                TelemetryAccess.current().recordPlayback(PlaybackSignal.Teardown(PlaybackEngine.LIBMPV, releaseTimeoutMs, failed = true))
            }
            SwingUtilities.invokeLater {
                callbacks.forEach { pending ->
                    runCatching {
                        pending.onFailed("Native player shutdown timed out. Please retry or quit Nuvio.")
                    }.onFailure { error -> log.w(error) { "release timeout callback failed" } }
                }
            }
        }, "nuvio-player-release-watchdog").apply {
            isDaemon = true
            start()
        }
    }

    fun dispose() {
        host.resetCursorVisibility()
        val accepted = synchronized(lifecycleLock) {
            if (releaseRequested) {
                false
            } else {
                pendingSource = null
                true
            }
        }
        if (!accepted) return
        host.onPeerReady = null
        stopLiveWindow()
        disposePlayerHandle()
    }

    private fun cancelPendingAttachment() {
        synchronized(lifecycleLock) {
            pendingSource = null
        }
        host.onPeerReady = null
    }

    private fun invalidateForRelease() {
        cancelPendingAttachment()
        host.onCursorActivity = null
        onAction = { false }
        onEvent = { _, _ -> false }
        onScrubChange = { false }
        onScrubFinished = { false }
    }

    private fun awaitInFlightCreates() {
        while (true) {
            val workers = synchronized(lifecycleLock) {
                createsInFlight.removeAll { worker -> !worker.isAlive }
                createsInFlight.toList()
            }
            if (workers.isEmpty()) return
            workers.forEach { worker -> awaitThreadCompletion(worker, "native create") }
        }
    }

    private fun awaitSwingCallbacksQueuedByCreates() {
        val completed = CountDownLatch(1)
        SwingUtilities.invokeLater { completed.countDown() }
        var interrupted = false
        while (true) {
            try {
                completed.await()
                break
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt()
            log.w { "interrupted while awaiting queued native create callbacks; completion was preserved" }
        }
    }

    private fun awaitThreadCompletion(thread: Thread?, operation: String) {
        if (thread == null || thread === Thread.currentThread()) return
        var interrupted = false
        while (thread.isAlive) {
            try {
                thread.join()
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt()
            log.w { "interrupted while awaiting $operation; completion was preserved" }
        }
    }

    private fun detachPlayerHandle(): Long = synchronized(lifecycleLock) {
        val current = handle
        handle = 0L
        lastSentControlsStructureKey = null
        current
    }

    private fun recordTerminalDisposeFailure(error: Throwable, operation: String, nativeHandle: Long) {
        synchronized(lifecycleLock) {
            terminalReleaseFailure = "Native player shutdown failed. Quit Nuvio before removing the player."
        }
        log.w(error) { "$operation dispose failed handle=$nativeHandle" }
    }

    /** Must be called while holding [lifecycleLock]. */
    private fun startTrackedDisposeLocked(current: Long) {
        val prior = disposeInFlight?.takeIf { it.isAlive }
        disposeInFlight = Thread(
            {
                awaitThreadCompletion(prior, "prior native teardown")
                awaitStateReads()
                timedNativeDispose(current)
                    .onFailure { error -> recordTerminalDisposeFailure(error, "native", current) }
            },
            "nuvio-player-dispose",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun disposePlayerHandle() {
        synchronized(lifecycleLock) {
            if (releaseRequested) return
            val current = handle
            if (current == 0L) return
            handle = 0L
            lastSentControlsStructureKey = null
            // Register and start teardown atomically so terminal release cannot sample an empty
            // worker slot between detaching the handle and starting native disposal.
            startTrackedDisposeLocked(current)
        }
    }

    override fun play() {
        log.d { "play handle=$handle" }
        handle.takeIf { it != 0L }?.let { NativePlayerBridge.setPaused(it, false) }
    }

    override fun pause() {
        log.d { "pause handle=$handle" }
        handle.takeIf { it != 0L }?.let { NativePlayerBridge.setPaused(it, true) }
    }

    override fun seekTo(positionMs: Long) {
        log.d { "seekTo positionMs=$positionMs handle=$handle" }
        handle.takeIf { it != 0L }?.let { nativeSeekTo(it, positionMs) }
    }

    override fun trySeekTo(positionMs: Long): Boolean {
        val current = handle.takeIf { it != 0L } ?: return false
        log.d { "trySeekTo positionMs=$positionMs handle=$current" }
        nativeSeekTo(current, positionMs)
        return true
    }

    override fun seekBy(offsetMs: Long) {
        log.d { "seekBy offsetMs=$offsetMs handle=$handle" }
        handle.takeIf { it != 0L }?.let { NativePlayerBridge.seekBy(it, offsetMs) }
    }

    /** "Start from beginning": re-attach the current source at 0:00 on this controller (see [retry]). */
    override fun restartFromBeginning() {
        val pending = pendingSource ?: return seekTo(0L)
        attach(
            sourceUrl = pending.sourceUrl,
            sourceHeaders = pending.requestedHeaders,
            lavfOptions = pending.lavfOptions,
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = pending.decoderPriority,
            nvidiaRtxSuperResolutionEnabled = pending.nvidiaRtxSuperResolutionEnabled,
            // The re-created player must open the same way: a panel source stays unverified, a reconnect of a
            // single-use link stays reconnect=0.
            tlsVerify = pending.tlsVerify,
            streamLavfOptions = pending.streamLavfOptions,
            nvidiaRtxHdrEnabled = pending.nvidiaRtxHdrEnabled,
            sourceAudioUrl = pending.audioUrl,
            disableAudio = pending.disableAudio,
            onError = pending.onError,
        )
    }

    /**
     * Upstream 8246e4d6d: the audio track failed to initialise (audio DRM), so re-open the same source
     * video-only from where it stopped. Fork: it opens exactly as before (requested headers through
     * [DesktopPlaybackUserAgent.openingHeaders], panel TLS, a single-use link's reconnect options), and the
     * position comes through [readState], never a bare bridge read.
     */
    override fun playWithoutAudio() {
        val pending = pendingSource ?: return
        // Never offered for one (AudioOnlyFallbackPolicy); a re-open would spend a single-use link.
        if (pending.streamLavfOptions != null) return
        val positionMs = readState<Long?>(null) { current -> nativePositionMs(current) }
            ?.takeIf { it > 0L }
            ?: pending.initialPositionMs
        attach(
            sourceUrl = pending.sourceUrl,
            sourceHeaders = pending.requestedHeaders,
            lavfOptions = pending.lavfOptions,
            playWhenReady = pending.playWhenReady,
            initialPositionMs = positionMs.coerceAtLeast(0L),
            decoderPriority = pending.decoderPriority,
            nvidiaRtxSuperResolutionEnabled = pending.nvidiaRtxSuperResolutionEnabled,
            tlsVerify = pending.tlsVerify,
            streamLavfOptions = pending.streamLavfOptions,
            nvidiaRtxHdrEnabled = pending.nvidiaRtxHdrEnabled,
            disableAudio = true,
            onError = pending.onError,
        )
    }

    override fun retry() {
        val pending = pendingSource ?: return
        attach(
            sourceUrl = pending.sourceUrl,
            sourceHeaders = pending.requestedHeaders,
            lavfOptions = pending.lavfOptions,
            playWhenReady = pending.playWhenReady,
            initialPositionMs = pending.initialPositionMs,
            decoderPriority = pending.decoderPriority,
            nvidiaRtxSuperResolutionEnabled = pending.nvidiaRtxSuperResolutionEnabled,
            // The re-created player must open the same way: a panel source stays unverified, a reconnect of a
            // single-use link stays reconnect=0.
            tlsVerify = pending.tlsVerify,
            streamLavfOptions = pending.streamLavfOptions,
            nvidiaRtxHdrEnabled = pending.nvidiaRtxHdrEnabled,
            sourceAudioUrl = pending.audioUrl,
            // A video-only player stays video-only on retry (its audio already failed to initialise).
            disableAudio = pending.disableAudio,
            onError = pending.onError,
        )
    }

    override fun setPlaybackSpeed(speed: Float) {
        log.d { "setPlaybackSpeed speed=$speed handle=$handle" }
        handle.takeIf { it != 0L }?.let { NativePlayerBridge.setSpeed(it, speed) }
    }

    override fun getStreamInfo(): PlayerStreamInfo {
        val current = handle.takeIf { it != 0L }
            ?: return PlayerStreamInfo(playerEngine = ENGINE_LABEL_LIBMPV)
        return runCatching {
            decodePlayerStreamInfo(NativePlayerBridge.streamInfoJson(current), ENGINE_LABEL_LIBMPV)
        }.getOrElse { error ->
            log.w(error) { "Failed to read native stream info" }
            PlayerStreamInfo(playerEngine = ENGINE_LABEL_LIBMPV)
        }
    }

    /** Telemetry's stream facts, from the decode-health shadow: unlike [getStreamInfo] it never reads mpv here. */
    override fun getTelemetryStreamInfo(): PlayerStreamInfo = decodeHealthShadow.streamInfo()

    override fun getAudioTracks(): List<AudioTrack> =
        decodeTracks { NativePlayerBridge.audioTracksJson(it) }.map { track ->
            AudioTrack(
                index = track.index,
                id = track.id,
                label = track.label,
                language = track.language.takeUnless(String::isBlank),
                isSelected = track.selected,
            )
        }

    override suspend fun getChapters(): List<PlayerChapter> {
        if (!PlayerSettingsRepository.uiState.value.androidExoChaptersEnabled) return emptyList()
        val current = handle.takeIf { it != 0L } ?: return emptyList()
        val count = NativePlayerBridge.stringProperty(current, "chapter-list/count").toIntOrNull() ?: return emptyList()
        return (0 until count).mapNotNull { index ->
            val seconds = NativePlayerBridge.stringProperty(current, "chapter-list/$index/time").toDoubleOrNull()
                ?: return@mapNotNull null
            PlayerChapter(
                startMs = (seconds * 1000.0).toLong(),
                title = NativePlayerBridge.stringProperty(current, "chapter-list/$index/title").takeIf { it.isNotBlank() },
            )
        }
    }

    override suspend fun getMediaInfo(): PlayerMediaInfo {
        val current = handle.takeIf { it != 0L } ?: return PlayerMediaInfo()
        return mpvMediaInfo { name -> NativePlayerBridge.stringProperty(current, name).takeIf { it.isNotBlank() } }
    }

    override fun getSubtitleTracks(): List<SubtitleTrack> {
        val externalTrackIds = externalSubtitleTrackIds()
        return decodeTracks { NativePlayerBridge.subtitleTracksJson(it) }
            .filterNot { it.id in externalTrackIds }
            .map { track ->
                SubtitleTrack(
                    index = track.index,
                    id = track.id,
                    label = track.label.takeUnless { it.equals(track.language, ignoreCase = true) }.orEmpty(),
                    language = track.language.takeUnless(String::isBlank),
                    isSelected = track.selected,
                    isForced = track.forced || inferForcedSubtitleTrack(
                        label = track.label,
                        language = track.language,
                        trackId = track.id,
                    ),
                    formatBadge = subtitleFormatBadgeForCodec(track.codec),
                )
            }
    }

    private fun externalSubtitleTrackIds(): Set<String> {
        val current = handle.takeIf { it != 0L } ?: return emptySet()
        val count = NativePlayerBridge.stringProperty(current, "track-list/count").toIntOrNull() ?: return emptySet()
        return (0 until count)
            .filter { index ->
                NativePlayerBridge.stringProperty(current, "track-list/$index/type") == "sub" &&
                    NativePlayerBridge.stringProperty(current, "track-list/$index/external") == "yes"
            }
            .map { index -> NativePlayerBridge.stringProperty(current, "track-list/$index/id") }
            .toSet()
    }

    override fun applyAudioLanguagePreferences(languages: List<String>) {
        handle.takeIf { it != 0L }?.let { NativePlayerBridge.setAudioLanguages(it, languages.joinToString(",")) }
        val trackIndex = findPreferredAudioTrackIndex(getAudioTracks(), languages)
        if (trackIndex >= 0) selectAudioTrack(trackIndex)
    }

    override fun selectAudioTrack(index: Int) {
        val current = handle.takeIf { it != 0L } ?: return
        val tracks = decodeTracks { NativePlayerBridge.audioTracksJson(it) }
        val trackId = resolveTrackId(index, tracks) ?: run {
            log.w { "selectAudioTrack missing track index=$index count=${tracks.size} handle=$current" }
            return
        }
        log.d { "selectAudioTrack index=$index trackId=$trackId count=${tracks.size} handle=$current" }
        NativePlayerBridge.selectAudioTrack(current, trackId)
    }

    override fun selectSubtitleTrack(index: Int) {
        val current = handle.takeIf { it != 0L } ?: return
        if (index < 0) {
            log.d { "selectSubtitleTrack off handle=$current" }
            NativePlayerBridge.selectSubtitleTrack(current, -1)
            return
        }
        val tracks = decodeTracks { NativePlayerBridge.subtitleTracksJson(it) }
        val trackId = resolveTrackId(index, tracks) ?: run {
            log.w { "selectSubtitleTrack missing track index=$index count=${tracks.size} handle=$current" }
            return
        }
        log.d { "selectSubtitleTrack index=$index trackId=$trackId count=${tracks.size} handle=$current" }
        NativePlayerBridge.selectSubtitleTrack(current, trackId)
        applyPendingSubtitleSettings()
    }

    override fun setSubtitleUri(url: String) {
        log.d { "setSubtitleUri ${url.toPlaybackLogKey()} handle=$handle" }
        handle.takeIf { it != 0L }?.let { current ->
            NativePlayerBridge.clearExternalSubtitles(current)
            NativePlayerBridge.addSubtitleUrl(current, url)
        }
    }

    override fun clearExternalSubtitle() {
        log.d { "clearExternalSubtitle handle=$handle" }
        handle.takeIf { it != 0L }?.let(NativePlayerBridge::clearExternalSubtitles)
    }

    override fun clearExternalSubtitleAndSelect(trackIndex: Int) {
        val current = handle.takeIf { it != 0L } ?: return
        val trackId = if (trackIndex < 0) {
            -1
        } else {
            val tracks = decodeTracks { NativePlayerBridge.subtitleTracksJson(it) }
            resolveTrackId(trackIndex, tracks) ?: run {
                log.w { "clearExternalSubtitleAndSelect missing track index=$trackIndex count=${tracks.size} handle=$current" }
                return
            }
        }
        log.d { "clearExternalSubtitleAndSelect trackIndex=$trackIndex trackId=$trackId handle=$current" }
        NativePlayerBridge.clearExternalSubtitlesAndSelect(current, trackId)
        applyPendingSubtitleSettings()
    }

    override fun setSubtitleVisible(visible: Boolean) {
        handle.takeIf { it != 0L }?.let { NativePlayerBridge.setSubtitleVisible(it, visible) }
    }

    override fun setSubtitleDelayMs(delayMs: Int) {
        val clamped = delayMs.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)
        pendingSubtitleDelayMs = clamped
        handle.takeIf { it != 0L }?.let { current ->
            NativePlayerBridge.setSubtitleDelayMs(current, clamped)
        }
    }

    override val supportsAssStyleCustomization = true

    /**
     * F4a: libmpv's `audio-delay` (seconds, float; positive delays the audio — mpv manual, Audio). Set
     * through the generic string setter, so an older native library without it degrades to no delay.
     */
    override val supportsAudioDelay: Boolean = true

    override fun setAudioDelayMs(delayMs: Int) {
        val clamped = delayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS)
        withLiveHandle { current ->
            NativePlayerBridge.setStringPropertiesSafely(current, listOf("audio-delay" to mpvAudioDelaySeconds(clamped)))
        }
    }

    override val rendersAssNatively = true

    override fun applySubtitleStyle(style: SubtitleStyleState, useLibass: Boolean) {
        pendingSubtitleStyle = style
        pendingUseLibass = !style.appearance.customizeAss
        handle.takeIf { it != 0L }?.let { current ->
            applySubtitleStyle(current, style, !style.appearance.customizeAss)
        }
    }

    private fun applyPendingSubtitleSettings() {
        val current = handle.takeIf { it != 0L } ?: return
        pendingSubtitleDelayMs?.let { delayMs ->
            NativePlayerBridge.setSubtitleDelayMs(current, delayMs)
        }
        pendingSubtitleStyle?.let { style ->
            applySubtitleStyle(current, style, pendingUseLibass)
        }
    }

    private fun applySubtitleStyle(handle: Long, style: SubtitleStyleState, useLibass: Boolean) {
        val shadow = style.toMpvSubtitleShadow()
        NativePlayerBridge.applySubtitleStyle(
            handle = handle,
            textColor = style.textColor.toMpvColorString(),
            backgroundColor = style.backgroundColor.toMpvColorString(),
            outlineColor = shadow.outlineColor,
            outlineSize = shadow.outlineSize,
            bold = style.bold,
            fontSize = style.toMpvSubtitleFontSize(),
            subPos = style.toMpvSubtitlePosition(),
            useLibass = useLibass,
            stripSdh = style.stripSdh,
        )
        // UX61/F47: box, outline and side padding from the shared mapping. Skipped with libass on,
        // where the track's own ASS styling is kept (the bridges skip their colours then too). The
        // sub-border-* names also cover the bundled macOS mpv 0.38, which lacks sub-outline-*.
        if (!useLibass) {
            NativePlayerBridge.setStringPropertiesSafely(
                handle,
                SubtitleStyleMpvMapping.properties(
                    backgroundColorHex = style.backgroundColor.toMpvColorString(),
                    backgroundAlpha = style.backgroundColor.alpha,
                    // Upstream's softened shadow may swap in a thin transparent outline (glyph guard):
                    // take the outline from it so this mapping does not undo that.
                    outlineColorHex = shadow.outlineColor,
                    outlineSize = shadow.outlineSize.toDouble(),
                    sideMarginPercent = style.sideMarginPercent,
                ),
            )
        }
        NativePlayerBridge.setSubtitleAppearance(
            handle = handle,
            font = SubtitleFontResolver.mpvFontName(style.appearance.fontId),
            fontsDir = SubtitleFontResolver.fontsDir(),
            shadowColor = shadow.color,
            shadowOffset = shadow.offset,
            shadowBlur = shadow.blur,
        )
    }

    private fun decodeTracks(readJson: (Long) -> String): List<NativeMpvTrack> {
        val current = handle.takeIf { it != 0L } ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<NativeMpvTrack>>(readJson(current))
        }.getOrDefault(emptyList())
    }
}

private fun String.toPlaybackLogKey(): String {
    val scheme = substringBefore(':', missingDelimiterValue = "unknown")
        .takeIf { it.isNotBlank() }
        ?: "unknown"
    return "scheme=$scheme length=$length hash=${hashCode()}"
}

private fun String.shouldLogNativeControlEvent(): Boolean {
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

@Serializable
private data class NativeMpvTrack(
    val index: Int = 0,
    val id: String = "",
    val label: String = "",
    val language: String = "",
    val codec: String = "",
    val selected: Boolean = false,
    val forced: Boolean = false,
)

private fun resolveTrackId(index: Int, tracks: List<NativeMpvTrack>): Int? =
    tracks.firstNotNullOfOrNull { track ->
        if (track.index == index) {
            track.id.toIntOrNull()
        } else {
            null
        }
    } ?: tracks.getOrNull(index)?.id?.toIntOrNull()

private fun Color.toMpvColorString(): String {
    val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)
    val redInt = (red * 255f).toInt().coerceIn(0, 255)
    val greenInt = (green * 255f).toInt().coerceIn(0, 255)
    val blueInt = (blue * 255f).toInt().coerceIn(0, 255)
    return buildString {
        append('#')
        append(alphaInt.toHexByte())
        append(redInt.toHexByte())
        append(greenInt.toHexByte())
        append(blueInt.toHexByte())
    }
}

private fun SubtitleStyleState.toMpvSubtitlePosition(): Int =
    (100 - (bottomOffset / 2)).coerceIn(0, 150)

private const val OUTLINED_SHADOW_OPACITY_SCALE = 0.47f

private data class MpvSubtitleShadow(
    val color: String,
    val offset: Float,
    val blur: Float,
    val outlineColor: String,
    val outlineSize: Float,
)

private fun SubtitleStyleState.toMpvSubtitleShadow(): MpvSubtitleShadow {
    val outlineSize = if (outlineEnabled) outlineWidth.toFloat() else 0f
    val outlineColor = outlineColor.toMpvColorString()
    if (!appearance.shadowEnabled) {
        return MpvSubtitleShadow(
            color = "#00000000",
            offset = 0f,
            blur = 0f,
            outlineColor = outlineColor,
            outlineSize = outlineSize,
        )
    }
    val softened = backgroundColor.alpha == 0f
    val needsGlyphGuard = softened && outlineSize == 0f
    val opacityScale = if (softened && !needsGlyphGuard) OUTLINED_SHADOW_OPACITY_SCALE else 1f
    val shadowAlpha = (appearance.shadowOpacity * 255 / 100 * opacityScale).roundToInt().coerceIn(0, 255)
    return MpvSubtitleShadow(
        color = "#" + shadowAlpha.toHexByte() + "000000",
        offset = appearance.shadowSize.toFloat(),
        blur = if (softened) (appearance.shadowSize * 0.5f + 1f).coerceIn(1.5f, 4f) else 0f,
        outlineColor = if (needsGlyphGuard) "#00000000" else outlineColor,
        outlineSize = if (needsGlyphGuard) 1f else outlineSize,
    )
}

private fun SubtitleStyleState.toMpvSubtitleFontSize(): Float =
    (fontSizeSp * 3f).coerceIn(18f, 120f)

private fun Int.toHexByte(): String {
    val digits = "0123456789ABCDEF"
    val value = coerceIn(0, 255)
    return buildString {
        append(digits[value / 16])
        append(digits[value % 16])
    }
}

private data class PendingSource(
    val sourceUrl: String,
    val headerLines: List<String>,
    val requestedHeaders: Map<String, String>,
    val fallbackFromHostCache: Boolean,
    val userAgentRetried: Boolean,
    val lavfOptions: String,
    val playWhenReady: Boolean,
    val initialPositionMs: Long,
    val decoderPriority: Int,
    val nvidiaRtxSuperResolutionEnabled: Boolean,
    val tlsVerify: Boolean,
    val streamLavfOptions: String?,
    val nvidiaRtxHdrEnabled: Boolean,
    val audioUrl: String?,
    val disableAudio: Boolean = false,
    val onError: (String?) -> Unit,
) {
    val iptvSource: Boolean get() = isIptvSource(tlsVerify, streamLavfOptions)
}

/** An IPTV panel source: opened unverified (PlaybackTlsPolicy.PermissivePanel) or as a single-use link. */
private fun isIptvSource(tlsVerify: Boolean, streamLavfOptions: String?): Boolean =
    !tlsVerify || streamLavfOptions != null

private fun Map<String, String>.toHeaderLines(): List<String> =
    entries.mapNotNull { (key, value) ->
        val cleanKey = key.trim()
        val cleanValue = value.trim()
        if (cleanKey.isBlank() || cleanValue.isBlank()) {
            null
        } else {
            "$cleanKey: $cleanValue"
        }
    }

private fun List<String>.toHeaderMap(): Map<String, String> =
    mapNotNull { line ->
        val separator = line.indexOf(':')
        if (separator <= 0) return@mapNotNull null
        line.substring(0, separator).trim() to line.substring(separator + 1).trim()
    }.toMap()

private fun String.toPlayerControlsAction(): PlayerControlsAction? =
    when (this) {
        "toggleChrome" -> PlayerControlsAction.ToggleChrome
        "back" -> PlayerControlsAction.Back
        "retryPlayback" -> PlayerControlsAction.RetryPlayback
        "sendReport" -> PlayerControlsAction.SendReport
        "playWithoutAudio" -> PlayerControlsAction.PlayWithoutAudio
        "toggleFullscreen" -> PlayerControlsAction.ToggleFullscreen
        "toggle" -> PlayerControlsAction.TogglePlayback
        "keyboardToggle" -> PlayerControlsAction.KeyboardTogglePlayback
        "seekBack" -> PlayerControlsAction.SeekBack
        "keyboardSeekBack" -> PlayerControlsAction.KeyboardSeekBack
        "seekForward" -> PlayerControlsAction.SeekForward
        "keyboardSeekForward" -> PlayerControlsAction.KeyboardSeekForward
        "keyboardVolumeDown" -> PlayerControlsAction.KeyboardVolumeDown
        "keyboardVolumeUp" -> PlayerControlsAction.KeyboardVolumeUp
        "pictureInPicture", "pip" -> PlayerControlsAction.PictureInPicture
        "resize" -> PlayerControlsAction.ResizeMode
        "speed" -> PlayerControlsAction.Speed
        "subtitles" -> PlayerControlsAction.Subtitles
        "audio" -> PlayerControlsAction.Audio
        "sources" -> PlayerControlsAction.Sources
        "episodes" -> PlayerControlsAction.Episodes
        "external" -> PlayerControlsAction.OpenExternalPlayer
        "submitIntro" -> PlayerControlsAction.SubmitIntro
        "videoSettings" -> PlayerControlsAction.VideoSettings
        else -> null
    }

private data class NativeControlsStructureKey(
    val state: PlayerControlsState,
    val isFullscreen: Boolean,
    val isInPip: Boolean,
)

internal fun PlayerControlsState.toControlsJson(isFullscreen: Boolean, onImageReady: () -> Unit = {}): String =
    buildString {
        append('{')
        appendJsonField("title", title)
        append(',')
        appendJsonField("episodeText", episodeText)
        append(',')
        appendJsonField("streamTitle", streamTitle)
        append(',')
        appendJsonField("providerName", providerName)
        append(',')
        appendJsonField("pauseOverlayEnabled", pauseOverlayEnabled)
        append(',')
        appendJsonField("pauseOverlayWatchingLabel", pauseOverlayWatchingLabel)
        append(',')
        appendJsonField("pauseOverlayLogo", pauseOverlayLogo.orEmpty())
        append(',')
        appendJsonField("pauseOverlayEpisodeInfo", pauseOverlayEpisodeInfo)
        append(',')
        appendJsonField("pauseOverlayEpisodeTitle", pauseOverlayEpisodeTitle)
        append(',')
        appendJsonField("pauseOverlayDescription", pauseOverlayDescription)
        append(',')
        appendJsonField("resizeModeLabel", resizeModeLabel)
        append(',')
        appendJsonField("playbackSpeedLabel", playbackSpeedLabel)
        append(',')
        appendJsonField("holdToSpeedEnabled", holdToSpeedEnabled)
        append(',')
        appendJsonField("arrowKeysToScreen", arrowKeysToScreen)
        append(',')
        appendJsonField("holdToSpeedValue", holdToSpeedValue)
        append(',')
        appendJsonField("isFullscreen", isFullscreen)
        append(',')
        appendJsonField("isLive", isLive)
        append(',')
        appendJsonField("liveRewindActive", liveRewindActive)
        append(',')
        appendJsonField("liveRewindStartMs", liveRewindStartMs)
        append(',')
        appendJsonField("liveRewindEndMs", liveRewindEndMs)
        append(',')
        appendJsonField("speedAvailable", speedAvailable)
        append(',')
        appendJsonField("audioDelayAvailable", audioDelayAvailable)
        append(',')
        appendJsonField("audioDelayMs", audioDelayMs)
        append(',')
        appendJsonField("audioDelayLabel", audioDelayLabel)
        append(',')
        appendJsonField("volumeLevel", volumeLevel)
        append(',')
        appendJsonField("subtitlesLabel", subtitlesLabel)
        append(',')
        appendJsonField("audioLabel", audioLabel)
        append(',')
        appendJsonField("sourcesLabel", sourcesLabel)
        append(',')
        appendJsonField("episodesLabel", episodesLabel)
        append(',')
        appendJsonField("externalPlayerLabel", externalPlayerLabel)
        append(',')
        appendJsonField("playLabel", playLabel)
        append(',')
        appendJsonField("pauseLabel", pauseLabel)
        append(',')
        appendJsonField("closeLabel", closeLabel)
        append(',')
        appendJsonField("mutedLabel", mutedLabel)
        append(',')
        appendJsonField("muteLabel", muteLabel)
        append(',')
        appendJsonField("unmuteLabel", unmuteLabel)
        append(',')
        appendJsonField("showRemainingTimeLabel", showRemainingTimeLabel)
        append(',')
        appendJsonField("showElapsedTimeLabel", showElapsedTimeLabel)
        append(',')
        appendJsonField("volumeLevelLabelFormat", volumeLevelLabelFormat)
        append(',')
        appendJsonField("submitIntroLabel", submitIntroLabel)
        append(',')
        appendJsonField("videoSettingsLabel", videoSettingsLabel)
        append(',')
        appendJsonField("playbackErrorTitle", playbackErrorTitle)
        append(',')
        appendJsonField("playbackErrorMessage", playbackErrorMessage)
        append(',')
        appendJsonField("playbackErrorActionLabel", playbackErrorActionLabel)
        append(',')
        appendJsonField("playbackErrorRetryLabel", playbackErrorRetryLabel)
        append(',')
        appendJsonField("playbackErrorReportLabel", playbackErrorReportLabel)
        append(',')
        appendJsonField("playbackErrorPlayWithoutAudioLabel", playbackErrorPlayWithoutAudioLabel)
        append(',')
        appendJsonField("sourcesPanelTitle", sourcesPanelTitle)
        append(',')
        appendJsonField("episodesPanelTitle", episodesPanelTitle)
        append(',')
        appendJsonField("streamsPanelTitle", streamsPanelTitle)
        append(',')
        appendJsonField("allFilterLabel", allFilterLabel)
        append(',')
        appendJsonField("reloadLabel", reloadLabel)
        append(',')
        appendJsonField("backLabel", backLabel)
        append(',')
        appendJsonField("panelCloseLabel", panelCloseLabel)
        append(',')
        appendJsonField("cancelLabel", cancelLabel)
        append(',')
        appendJsonField("playingLabel", playingLabel)
        append(',')
        appendJsonField("noStreamsLabel", noStreamsLabel)
        append(',')
        appendJsonField("noEpisodesLabel", noEpisodesLabel)
        append(',')
        appendJsonField("submitIntroPanelTitle", submitIntroPanelTitle)
        append(',')
        appendJsonField("submitIntroSegmentTypeLabel", submitIntroSegmentTypeLabel)
        append(',')
        appendJsonField("submitIntroSegmentIntroLabel", submitIntroSegmentIntroLabel)
        append(',')
        appendJsonField("submitIntroSegmentRecapLabel", submitIntroSegmentRecapLabel)
        append(',')
        appendJsonField("submitIntroSegmentOutroLabel", submitIntroSegmentOutroLabel)
        append(',')
        appendJsonField("submitIntroStartTimeLabel", submitIntroStartTimeLabel)
        append(',')
        appendJsonField("submitIntroEndTimeLabel", submitIntroEndTimeLabel)
        append(',')
        appendJsonField("submitIntroCaptureLabel", submitIntroCaptureLabel)
        append(',')
        appendJsonField("submitIntroSubmitLabel", submitIntroSubmitLabel)
        append(',')
        appendJsonField("p2pConsentTitle", p2pConsentTitle)
        append(',')
        appendJsonField("p2pConsentBody", p2pConsentBody)
        append(',')
        appendJsonField("p2pConsentEnableLabel", p2pConsentEnableLabel)
        append(',')
        appendJsonField("p2pConsentCancelLabel", p2pConsentCancelLabel)
        append(',')
        appendJsonField("speedPanelTitle", speedPanelTitle)
        append(',')
        appendJsonField("audioTracksPanelTitle", audioTracksPanelTitle)
        append(',')
        appendJsonField("noAudioTracksLabel", noAudioTracksLabel)
        append(',')
        appendJsonField("subtitlesPanelTitle", subtitlesPanelTitle)
        append(',')
        appendJsonField("subtitleLanguagesLabel", subtitleLanguagesLabel)
        append(',')
        appendJsonField("subtitleBuiltInTabLabel", subtitleBuiltInTabLabel)
        append(',')
        appendJsonField("subtitleAddonsTabLabel", subtitleAddonsTabLabel)
        append(',')
        appendJsonField("subtitleStyleTabLabel", subtitleStyleTabLabel)
        append(',')
        appendJsonField("customSubtitleStyleLabel", customSubtitleStyleLabel)
        append(',')
        appendJsonField("forcedLabel", forcedLabel)
        append(',')
        appendJsonField("noneLabel", noneLabel)
        append(',')
        appendJsonField("noSubtitlesLabel", noSubtitlesLabel)
        append(',')
        appendJsonField("subtitleDelayLabel", subtitleDelayLabel)
        append(',')
        appendJsonField("resetLabel", resetLabel)
        append(',')
        appendJsonField("autoSyncLabel", autoSyncLabel)
        append(',')
        appendJsonField("reloadSmallLabel", reloadSmallLabel)
        append(',')
        appendJsonField("captureLineLabel", captureLineLabel)
        append(',')
        appendJsonField("selectAddonSubtitleFirstLabel", selectAddonSubtitleFirstLabel)
        append(',')
        appendJsonField("loadingSubtitleLinesLabel", loadingSubtitleLinesLabel)
        append(',')
        appendJsonField("fontSizeLabel", fontSizeLabel)
        append(',')
        appendJsonField("outlineLabel", outlineLabel)
        append(',')
        appendJsonField("boldLabel", boldLabel)
        append(',')
        appendJsonField("bottomOffsetLabel", bottomOffsetLabel)
        append(',')
        appendJsonField("sidePaddingLabel", sidePaddingLabel)
        append(',')
        appendJsonField("colorLabel", colorLabel)
        append(',')
        appendJsonField("textOpacityLabel", textOpacityLabel)
        append(',')
        appendJsonField("outlineColorLabel", outlineColorLabel)
        append(',')
        appendJsonField("fontLabel", fontLabel)
        append(',')
        appendJsonField("backgroundColorLabel", backgroundColorLabel)
        append(',')
        appendJsonField("backgroundOpacityLabel", backgroundOpacityLabel)
        append(',')
        appendJsonField("fontImportLabel", fontImportLabel)
        append(',')
        appendJsonField("fontImportHint", fontImportHint)
        append(',')
        appendJsonField("fontImportError", fontImportError)
        append(',')
        appendJsonField("doneLabel", doneLabel)
        append(',')
        appendJsonField("fontRemoveLabel", fontRemoveLabel)
        append(',')
        appendJsonField("subtitleFontImportFailed", subtitleFontImportFailed)
        append(',')
        appendJsonField("shadowLabel", shadowLabel)
        append(',')
        appendJsonField("shadowOpacityLabel", shadowOpacityLabel)
        append(',')
        appendJsonField("shadowSizeLabel", shadowSizeLabel)
        append(',')
        appendJsonArrayField("subtitleFonts", subtitleFonts) {
            append("{\"id\":").append(it.id.toJsonString())
            append(",\"label\":").append(it.label.toJsonString())
            append('}')
        }
        append(',')
        appendJsonField("noSubtitleLinesFoundLabel", noSubtitleLinesFoundLabel)
        append(',')
        appendJsonField("resetDefaultsLabel", resetDefaultsLabel)
        append(',')
        appendJsonField("onLabel", onLabel)
        append(',')
        appendJsonField("offLabel", offLabel)
        append(',')
        appendJsonField("themeAccentColor", themeAccentColor)
        append(',')
        appendJsonArrayField("themeAccentGradientColors", themeAccentGradientColors) { append(it.toJsonString()) }
        append(',')
        appendJsonField("themeAccentStrongColor", themeAccentStrongColor)
        append(',')
        appendJsonField("themeOnAccentColor", themeOnAccentColor)
        append(',')
        appendJsonField("themeFocusColor", themeFocusColor)
        append(',')
        appendJsonField("themeSelectedSurfaceColor", themeSelectedSurfaceColor)
        append(',')
        appendJsonField("themeSelectedSurfaceHoverColor", themeSelectedSurfaceHoverColor)
        append(',')
        appendJsonField("themeSelectedRingColor", themeSelectedRingColor)
        append(',')
        appendJsonField("themeTimelineFillColor", themeTimelineFillColor)
        append(',')
        appendJsonField("themeTimelineTrackColor", themeTimelineTrackColor)
        append(',')
        appendJsonField("themeBufferingColor", themeBufferingColor)
        append(',')
        appendJsonField("themeBufferingTrackColor", themeBufferingTrackColor)
        append(',')
        appendJsonField("themeControlForegroundColor", themeControlForegroundColor)
        append(',')
        appendJsonField("themeSurfaceElevatedColor", themeSurfaceElevatedColor)
        append(',')
        appendJsonField("themeSurfaceCardColor", themeSurfaceCardColor)
        append(',')
        appendJsonField("themeSurfacePopoverColor", themeSurfacePopoverColor)
        append(',')
        appendJsonField("themeTextPrimaryColor", themeTextPrimaryColor)
        append(',')
        appendJsonField("themeTextSecondaryColor", themeTextSecondaryColor)
        append(',')
        appendJsonField("themeTextMutedColor", themeTextMutedColor)
        append(',')
        appendJsonField("themeBorderDefaultColor", themeBorderDefaultColor)
        append(',')
        appendJsonField("themeDangerColor", themeDangerColor)
        append(',')
        appendJsonField("isPlaying", isPlaying)
        append(',')
        appendJsonField("isLoading", isLoading)
        append(',')
        appendJsonField(
            "pipLabel",
            if (DesktopHostOs.current == DesktopHostOs.WINDOWS ||
                DesktopHostOs.current == DesktopHostOs.MACOS
            ) {
                pipLabel
            } else {
                ""
            },
        )
        append(',')
        appendJsonField("playbackResyncToken", playbackResyncToken)
        append(',')
        appendJsonField("lockLabel", lockLabel)
        append(',')
        appendJsonField("unlockLabel", unlockLabel)
        append(',')
        appendJsonField("isInPip", DesktopPlayerPictureInPicture.isEnabled)
        append(',')
        appendJsonField("controlsVisible", controlsVisible)
        append(',')
        appendJsonArrayField("parentalWarnings", parentalWarnings) { appendParentalWarningJson(it) }
        append(',')
        appendJsonField("showParentalGuide", showParentalGuide)
        append(',')
        appendJsonField("showOpeningOverlay", showOpeningOverlay)
        append(',')
        appendJsonField("openingArtwork", openingArtwork.orEmpty())
        append(',')
        appendJsonField("openingLogo", openingLogo.orEmpty())
        append(',')
        appendJsonField("openingTitle", openingTitle)
        append(',')
        appendJsonField("openingMessage", openingMessage.orEmpty())
        append(',')
        appendJsonField("openingProgress", openingProgress)
        append(',')
        appendJsonField("skipPromptVisible", skipPromptVisible)
        append(',')
        appendJsonField("skipPromptLabel", skipPromptLabel)
        append(',')
        appendJsonField("skipPromptStartMs", skipPromptStartMs)
        append(',')
        appendJsonField("skipPromptEndMs", skipPromptEndMs)
        append(',')
        appendJsonField("skipPromptDismissed", skipPromptDismissed)
        append(',')
        appendJsonField("nextEpisodeVisible", nextEpisodeVisible)
        append(',')
        appendJsonField("nextEpisodeHeaderLabel", nextEpisodeHeaderLabel)
        append(',')
        appendJsonField("nextEpisodeTitle", nextEpisodeTitle)
        append(',')
        appendJsonField("nextEpisodeThumbnail", nextEpisodeThumbnail)
        append(',')
        appendJsonField("nextEpisodeThumbnailBlurred", nextEpisodeThumbnailBlurred)
        append(',')
        appendJsonField("nextEpisodeStatus", nextEpisodeStatus)
        append(',')
        appendJsonField("nextEpisodeActionLabel", nextEpisodeActionLabel)
        append(',')
        appendJsonField("nextEpisodePlayable", nextEpisodePlayable)
        append(',')
        appendJsonField("nextEpisodeExitLabel", nextEpisodeExitLabel)
        append(',')
        appendJsonField("showSubmitIntro", showSubmitIntro)
        append(',')
        appendJsonField("showVideoSettings", showVideoSettings)
        append(',')
        appendJsonField("showSources", showSources)
        append(',')
        appendJsonField("showEpisodes", showEpisodes)
        append(',')
        appendJsonField("showExternalPlayer", showExternalPlayer)
        append(',')
        appendJsonField("durationMs", durationMs)
        append(',')
        appendJsonField("positionMs", positionMs)
        append(',')
        appendJsonField("bufferedPositionMs", bufferedPositionMs)
        append(',')
        appendJsonField("sourceIsLoading", sourceIsLoading)
        append(',')
        appendJsonArrayField("sourceFilters", sourceFilters) { appendFilterItemJson(it) }
        append(',')
        appendJsonArrayField("sourceItems", sourceItems) { appendSourceItemJson(it) }
        append(',')
        appendJsonArrayField("episodeItems", episodeItems) { appendEpisodeItemJson(it) }
        append(',')
        appendJsonArrayField("episodeSeasons", episodeSeasons) { appendSeasonItemJson(it) }
        append(',')
        appendJsonField("episodeStreamsVisible", episodeStreamsVisible)
        append(',')
        appendJsonField("episodeStreamsIsLoading", episodeStreamsIsLoading)
        append(',')
        appendJsonField("selectedEpisodeLabel", selectedEpisodeLabel)
        append(',')
        appendJsonArrayField("episodeStreamFilters", episodeStreamFilters) { appendFilterItemJson(it) }
        append(',')
        appendJsonArrayField("episodeStreamItems", episodeStreamItems) { appendSourceItemJson(it) }
        append(',')
        appendJsonField("blurUnwatchedEpisodes", blurUnwatchedEpisodes)
        append(',')
        appendJsonField("submitIntroSegmentType", submitIntroSegmentType)
        append(',')
        appendJsonField("submitIntroContentKey", submitIntroContentKey)
        append(',')
        appendJsonField("submitIntroStartTime", submitIntroStartTime)
        append(',')
        appendJsonField("submitIntroEndTime", submitIntroEndTime)
        append(',')
        appendJsonField("isSubmitIntroSubmitting", isSubmitIntroSubmitting)
        append(',')
        appendJsonField("submitIntroStatusMessage", submitIntroStatusMessage)
        append(',')
        appendJsonField("showP2pConsent", showP2pConsent)
        append(',')
        appendJsonField("subtitleActiveTab", subtitleActiveTab)
        append(',')
        appendJsonArrayField("subtitleLanguageItems", subtitleLanguageItems) { appendSubtitleLanguageItemJson(it) }
        append(',')
        appendJsonArrayField("subtitleOptionItems", subtitleOptionItems) { appendSubtitleOptionItemJson(it) }
        append(',')
        appendJsonField("selectedSubtitleLanguageKey", selectedSubtitleLanguageKey)
        append(',')
        appendJsonField("selectedSubtitleOptionId", selectedSubtitleOptionId)
        append(',')
        appendJsonArrayField("addonSubtitleItems", addonSubtitleItems) { appendAddonSubtitleItemJson(it) }
        append(',')
        appendJsonField("isLoadingAddonSubtitles", isLoadingAddonSubtitles)
        append(',')
        appendJsonField("selectedAddonSubtitleId", selectedAddonSubtitleId)
        append(',')
        appendJsonField("useCustomSubtitles", useCustomSubtitles)
        append(',')
        appendJsonField("showCustomSubtitleStyleToggle", showCustomSubtitleStyleToggle)
        append(',')
        appendJsonField("customSubtitleStylingEnabled", customSubtitleStylingEnabled)
        append(',')
        appendJsonField("subtitleDelayMs", subtitleDelayMs)
        append(',')
        appendJsonField("hasSelectedAddonSubtitle", hasSelectedAddonSubtitle)
        append(',')
        appendJsonField("subtitleAutoSyncCapturedPositionMs", subtitleAutoSyncCapturedPositionMs)
        append(',')
        appendJsonArrayField("subtitleAutoSyncCues", subtitleAutoSyncCues) { appendSubtitleCueItemJson(it) }
        append(',')
        appendJsonField("subtitleAutoSyncIsLoading", subtitleAutoSyncIsLoading)
        append(',')
        appendJsonField("subtitleAutoSyncErrorMessage", subtitleAutoSyncErrorMessage)
        append(',')
        appendJsonField("subtitleStyle", subtitleStyle)
        append(',')
        appendJsonArrayField("subtitleColorSwatches", SubtitleColorSwatches.map { it.toStorageHexString() }) { append(it.toJsonString()) }
        append(',')
        appendJsonArrayField("subtitleOutlineColorSwatches", SubtitleOutlineColorSwatches.map { it.toStorageHexString() }) { append(it.toJsonString()) }
        append(',')
        appendJsonField("closeModalsToken", closeModalsToken)
        append(',')
        appendJsonField("submitIntroSuccessToken", submitIntroSuccessToken)
        append(',')
        appendJsonField("notificationMessage", notificationMessage)
        append(',')
        appendJsonField("notificationToken", notificationToken)
        append(',')
        appendJsonArrayField("badges", badges) {
            append("{\"name\":").append(it.name.toJsonString())
            append(",\"imageUrl\":").append(it.imageURL.toJsonString())
            append(",\"tagColor\":").append(it.tagColor.toJsonString())
            append(",\"tagStyle\":").append(it.tagStyle.toJsonString())
            append(",\"borderColor\":").append(it.borderColor.toJsonString())
            append('}')
        }
        append(',')
        appendJsonArrayField("chapters", chapters) {
            append("{\"startMs\":").append(it.startMs)
            append(",\"title\":").append(it.title.toJsonString())
            append('}')
        }
        append(',')
        appendJsonField("chapterTitleEnabled", chapterTitleEnabled)
        append(',')
        appendJsonField("chaptersLabel", chaptersLabel)
        append(',')
        appendJsonField("chaptersPanelTitle", chaptersPanelTitle)
        append(',')
        appendJsonField("chapterRemainingTemplate", chapterRemainingTemplate)
        append(',')
        appendJsonField("autoSyncedLabel", autoSyncedLabel)
        append(',')
        appendJsonField("subtitleSyncState", subtitleSyncState)
        append(',')
        appendJsonField("subtitleSyncStateLabel", subtitleSyncStateLabel)
        append(',')
        appendJsonField("subtitleSyncStatusTitle", subtitleSyncStatusTitle)
        append(',')
        appendJsonField("streamInfoLabel", streamInfoLabel)
        append(',')
        appendJsonArrayField("streamInfoSections", streamInfoSections) { section ->
            append("{\"title\":").append(section.title.toJsonString())
            append(",\"logo\":").append((section.logo ?: "").toJsonString())
            append(",\"name\":").append((section.name ?: "").toJsonString())
            append(",\"subtitle\":").append((section.subtitle ?: "").toJsonString())
            append(",\"description\":").append((section.description ?: "").toJsonString())
            append(",\"items\":[")
            section.items.forEachIndexed { index, item ->
                if (index > 0) append(',')
                append("{\"label\":").append(item.label.toJsonString())
                append(",\"value\":").append(item.value.toJsonString())
                append('}')
            }
            append("]}")
        }
        append(",\"party\":")
        append(partyJson.encodeToString(PlayerControlPartyState.serializer(), party.withWebviewImages(onImageReady)))
        append('}')
    }

private val partyJson = Json { encodeDefaults = true }

private fun PlayerControlPartyState.withWebviewImages(onImageReady: () -> Unit): PlayerControlPartyState =
    copy(profile = profile.copy(imageUrl = if (active) "" else WebviewImages.resolve(profile.imageUrl, onImageReady)))

private fun PlayerControlsState.nativeControlsStructureKey(): PlayerControlsState =
    copy(
        isPlaying = false,
        isLoading = false,
        durationMs = 0L,
        positionMs = 0L,
        bufferedPositionMs = 0L,
    )

private fun StringBuilder.appendJsonField(name: String, value: String) {
    append('"').append(name).append("\":")
    append(value.toJsonString())
}

private fun StringBuilder.appendJsonField(name: String, value: Boolean) {
    append('"').append(name).append("\":").append(value)
}

private fun StringBuilder.appendJsonField(name: String, value: Long) {
    append('"').append(name).append("\":").append(value)
}

private fun StringBuilder.appendJsonField(name: String, value: Float?) {
    append('"').append(name).append("\":")
    if (value == null || value.isNaN() || value.isInfinite()) {
        append("null")
    } else if (name == "holdToSpeedValue") {
        append(value.coerceIn(1f, 4f))
    } else {
        append(value.coerceIn(0f, 1f))
    }
}

private fun StringBuilder.appendJsonField(name: String, value: Int) {
    append('"').append(name).append("\":").append(value)
}

private fun StringBuilder.appendJsonField(name: String, value: SubtitleStyleState) {
    append('"').append(name).append("\":")
    appendSubtitleStyleJson(value)
}

private inline fun <T> StringBuilder.appendJsonArrayField(
    name: String,
    values: List<T>,
    appendValue: StringBuilder.(T) -> Unit,
) {
    append('"').append(name).append("\":[")
    values.forEachIndexed { index, value ->
        if (index > 0) append(',')
        appendValue(value)
    }
    append(']')
}

private fun StringBuilder.appendFilterItemJson(item: PlayerControlFilterItem) {
    append('{')
    appendJsonField("id", item.id)
    append(',')
    appendJsonField("label", item.label)
    append(',')
    appendJsonField("isSelected", item.isSelected)
    append(',')
    appendJsonField("isLoading", item.isLoading)
    append(',')
    appendJsonField("hasError", item.hasError)
    append('}')
}

private fun StringBuilder.appendSeasonItemJson(item: PlayerControlSeasonItem) {
    append('{')
    appendJsonField("season", item.season)
    append(',')
    appendJsonField("label", item.label)
    append(',')
    appendJsonField("isSelected", item.isSelected)
    append('}')
}

private fun StringBuilder.appendSourceItemJson(item: PlayerControlSourceItem) {
    append('{')
    appendJsonField("index", item.index)
    append(',')
    appendJsonField("filterId", item.filterId)
    append(',')
    appendJsonField("label", item.label)
    append(',')
    appendJsonField("subtitle", item.subtitle)
    append(',')
    appendJsonField("addonName", item.addonName)
    append(',')
    appendJsonField("addonLogo", item.addonLogo)
    append(',')
    appendJsonField("showAddonLogo", item.showAddonLogo)
    append(',')
    appendJsonField("isCurrent", item.isCurrent)
    append(',')
    appendJsonField("isEnabled", item.isEnabled)
    append(',')
    appendJsonField("formattedSize", item.formattedSize)
    append(',')
    appendJsonField("badgePlacement", item.badgePlacement)
    append(',')
    appendJsonArrayField("badges", item.badges) { badge ->
        append('{')
        appendJsonField("name", badge.name)
        append(',')
        appendJsonField("imageURL", badge.imageURL)
        append(',')
        appendJsonField("tagColor", badge.tagColor)
        append(',')
        appendJsonField("tagStyle", badge.tagStyle)
        append(',')
        appendJsonField("borderColor", badge.borderColor)
        append('}')
    }
    append('}')
}

private fun StringBuilder.appendEpisodeItemJson(item: PlayerControlEpisodeItem) {
    append('{')
    appendJsonField("index", item.index)
    append(',')
    appendJsonField("id", item.id)
    append(',')
    appendJsonField("title", item.title)
    append(',')
    appendJsonField("code", item.code)
    append(',')
    appendJsonField("overview", item.overview)
    append(',')
    appendJsonField("thumbnail", item.thumbnail)
    append(',')
    appendJsonField("released", item.released)
    append(',')
    appendJsonField("season", item.season)
    append(',')
    appendJsonField("episode", item.episode)
    append(',')
    appendJsonField("isCurrent", item.isCurrent)
    append(',')
    appendJsonField("isWatched", item.isWatched)
    append('}')
}

private fun StringBuilder.appendAddonSubtitleItemJson(item: PlayerControlAddonSubtitleItem) {
    append('{')
    appendJsonField("index", item.index)
    append(',')
    appendJsonField("id", item.id)
    append(',')
    appendJsonField("display", item.display)
    append(',')
    appendJsonField("language", item.language)
    append(',')
    appendJsonField("languageLabel", item.languageLabel)
    append(',')
    appendJsonField("addonName", item.addonName)
    append(',')
    appendJsonField("isSelected", item.isSelected)
    append('}')
}

private fun StringBuilder.appendSubtitleLanguageItemJson(item: PlayerControlSubtitleLanguageItem) {
    append('{')
    appendJsonField("key", item.key)
    append(',')
    appendJsonField("label", item.label)
    append(',')
    appendJsonField("count", item.count)
    append(',')
    appendJsonField("isSelected", item.isSelected)
    append('}')
}

private fun StringBuilder.appendSubtitleOptionItemJson(item: PlayerControlSubtitleOptionItem) {
    append('{')
    appendJsonField("id", item.id)
    append(',')
    appendJsonField("languageKey", item.languageKey)
    append(',')
    appendJsonField("kind", item.kind)
    append(',')
    appendJsonField("index", item.index)
    append(',')
    appendJsonField("sourceLabel", item.sourceLabel)
    append(',')
    appendJsonField("title", item.title)
    append(',')
    appendJsonField("metadata", item.metadata)
    append(',')
    appendJsonField("formatBadge", item.formatBadge)
    append(',')
    appendJsonField("isSelected", item.isSelected)
    append(',')
    appendJsonField("isAutoSynced", item.isAutoSynced)
    append('}')
}

private fun StringBuilder.appendSubtitleCueItemJson(item: PlayerControlSubtitleCueItem) {
    append('{')
    appendJsonField("index", item.index)
    append(',')
    appendJsonField("timeMs", item.timeMs)
    append(',')
    appendJsonField("timeLabel", item.timeLabel)
    append(',')
    appendJsonField("text", item.text)
    append('}')
}

private fun StringBuilder.appendParentalWarningJson(item: ParentalWarning) {
    append('{')
    appendJsonField("label", item.label)
    append(',')
    appendJsonField("severity", item.severity)
    append('}')
}

private fun StringBuilder.appendSubtitleStyleJson(style: SubtitleStyleState) {
    append('{')
    appendJsonField("textColor", style.textColor.toStorageHexString())
    append(',')
    appendJsonField("outlineColor", style.outlineColor.toStorageHexString())
    append(',')
    appendJsonField("backgroundColor", style.backgroundColor.toStorageHexString())
    append(',')
    appendJsonField("outlineEnabled", style.outlineEnabled)
    append(',')
    appendJsonField("bold", style.bold)
    append(',')
    appendJsonField("fontSizeSp", style.fontSizeSp)
    append(',')
    appendJsonField("bottomOffset", style.bottomOffset)
    append(',')
    appendJsonField("sideMarginPercent", style.sideMarginPercent)
    append(',')
    appendJsonField("fontId", style.appearance.fontId)
    append(',')
    appendJsonField("shadowEnabled", style.appearance.shadowEnabled)
    append(',')
    appendJsonField("shadowOpacity", style.appearance.shadowOpacity)
    append(',')
    appendJsonField("shadowSize", style.appearance.shadowSize)
    append('}')
}

private fun String.toJsonString(): String =
    buildString(length + 2) {
        append('"')
        for (char in this@toJsonString) {
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (char.code < 0x20) {
                        append("\\u")
                        append(char.code.toString(16).padStart(4, '0'))
                    } else {
                        append(char)
                    }
                }
            }
        }
        append('"')
    }
