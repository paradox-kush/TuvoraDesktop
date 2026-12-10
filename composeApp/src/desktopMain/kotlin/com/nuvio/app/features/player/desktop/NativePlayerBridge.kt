package com.nuvio.app.features.player.desktop

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopCache
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal interface NativePlayerEventSink {
    fun onPlayerEvent(type: String, value: Double)
    fun onPlayerLog(prefix: String, level: Int, text: String)
}

internal object NativePlayerBridge {
    private val windowsNativeRuntimeDependencyNames = listOf(
        "vcruntime140.dll",
        "vcruntime140_1.dll",
        "msvcp140.dll",
        "msvcp140_1.dll",
        "msvcp140_2.dll",
        "msvcp140_atomic_wait.dll",
        "msvcp140_codecvt_ids.dll",
        "concrt140.dll",
        "WebView2Loader.dll",
    )
    // Declared before loadFailure so the value recorded while loading is not reset by a later initializer.
    @Volatile
    var nativeLibraryDirectory: File? = null
        private set
    private val preloadStarted = AtomicBoolean(false)

    private val log = Logger.withTag("NativePlayerBridge")

    private val loadFailure: Throwable? = try {
        loadNativeLibrary()
        null
    } catch (error: Throwable) {
        log.e(error) { "native player library failed to load" }
        error
    }

    fun ensureLoaded() {
        val failure = loadFailure ?: return
        throw IllegalStateException(
            "Native player failed to load: ${failure.javaClass.simpleName}: ${failure.message}",
            failure,
        )
    }

    /**
     * Linux only: initialize GTK before any AWT/Compose/Skia code runs, so GDK's
     * types are registered once and canonically (prevents a GdkDisplayManager
     * GType conflict with Skiko on some JDK builds). Must be the first thing
     * main() calls. Approach from skoruppa's linux-webkitgtk branch.
     */
    external fun initGtkEarly(): Boolean

    external fun create(
        hostViewPtr: Long,
        hostX: Int,
        hostY: Int,
        hostWidth: Int,
        hostHeight: Int,
        needsBoundedChild: Boolean,
        sourceUrl: String,
        headerLines: Array<String>,
        lavfOptions: String,
        playWhenReady: Boolean,
        initialPositionMs: Long,
        controlsPageUrl: String,
        decoderPriority: Int,
        nvidiaRtxSuperResolutionEnabled: Boolean,
        nvidiaRtxHdrEnabled: Boolean,
        eventSink: NativePlayerEventSink,
    ): Long

    external fun dispose(handle: Long)
    external fun updateHostBounds(handle: Long, x: Int, y: Int, width: Int, height: Int)
    external fun updateControls(handle: Long, controlsJson: String)

    /** macOS only: title, episode line, and poster for the system now-playing widget (Control Center). */
    external fun setNowPlayingMetadata(handle: Long, title: String, subtitle: String, artworkUrl: String)
    external fun requestFocus(handle: Long)
    external fun beginWindowDrag(handle: Long)
    external fun setWindowResizable(windowHwnd: Long, enabled: Boolean)
    external fun setWindowAspectRatio(windowHwnd: Long, ratio: Float)
    external fun layoutNativeSubviews(handle: Long)
    private external fun reparentSurfaceNative(handle: Long, hostViewPtr: Long)

    fun reparentSurface(handle: Long, hostViewPtr: Long): Boolean =
        runCatching { reparentSurfaceNative(handle, hostViewPtr) }.isSuccess
    external fun setPaused(handle: Long, paused: Boolean)
    external fun seekTo(handle: Long, positionMs: Long)
    external fun seekBy(handle: Long, offsetMs: Long)
    external fun setSpeed(handle: Long, speed: Float)
    external fun adjustVolume(handle: Long, delta: Float)
    external fun setVolume(handle: Long, level: Float)
    external fun volume(handle: Long): Float
    external fun setResizeMode(handle: Long, mode: Int)

    /**
     * Generic mpv property setter for the shared Kotlin policies ([com.nuvio.app.features.player.VideoZoomPolicy],
     * [com.nuvio.app.features.player.SubtitleStyleMpvMapping]): commonMain picks names and values, the
     * native bridges only apply them. Use [setStringPropertiesSafely] — an older native library
     * without this symbol must degrade, not crash.
     */
    external fun setStringProperties(handle: Long, names: Array<String>, values: Array<String>)

    /**
     * macOS native only (so far): whether the NEXT [create] makes libmpv verify TLS certificates (`tls-verify`). The bundled
     * libmpv defaults to "no" - proved by playing a self-signed https stream - so the bridge now defaults to "yes" and only an
     * IPTV panel source (see PlaybackTlsPolicy) asks for "no". Consumed by the next create, then back to "yes".
     * Use [setTlsVerifyForNextCreateSafely]: a native library without this symbol (Windows/Linux builds until their bridges
     * get the same option) must degrade to libmpv's own default, not crash.
     */
    private external fun setTlsVerifyForNextCreate(verify: Boolean)

    /** True when the native library took the setting. */
    fun setTlsVerifyForNextCreateSafely(verify: Boolean): Boolean =
        runCatching { setTlsVerifyForNextCreate(verify) }.isSuccess

    /**
     * The `stream-lavf-o` the NEXT [create] opens with; empty = the bridge's own reconnect defaults. A single-use
     * Stalker link gets reconnect=0 ([com.nuvio.app.features.player.LiveLinkReconnectPolicy]). Consumed by that
     * create. Use [setStreamLavfOptionsForNextCreateSafely]: an older native library without the symbol must degrade
     * to its defaults (the old behaviour), not crash.
     */
    private external fun setStreamLavfOptionsForNextCreate(options: String)

    /** True when the native library took the setting. */
    fun setStreamLavfOptionsForNextCreateSafely(options: String): Boolean =
        runCatching { setStreamLavfOptionsForNextCreate(options) }.isSuccess

    /**
     * Extra `loadfile` per-file options (`opt1=v1,opt2=v2`) the NEXT [create] loads its source with, joined after the
     * bridge's own `start=`; empty = none. Carries a split source's separate audio as `audio-files-append=%n%<url>`
     * ([com.nuvio.app.features.player.MpvExternalAudio]) - a trailer popup's YouTube audio, which was dropped and played
     * silent. Consumed by that create. Use [setLoadfileOptionsForNextCreateSafely]: an older native library without the
     * symbol must degrade (the source plays without the separate audio, as before), not crash.
     */
    private external fun setLoadfileOptionsForNextCreate(options: String)

    /** True when the native library took the setting. */
    fun setLoadfileOptionsForNextCreateSafely(options: String): Boolean =
        runCatching { setLoadfileOptionsForNextCreate(options) }.isSuccess

    fun setStringPropertiesSafely(handle: Long, properties: List<Pair<String, String>>) {
        if (handle == 0L || properties.isEmpty()) return
        runCatching {
            setStringProperties(
                handle,
                properties.map { it.first }.toTypedArray(),
                properties.map { it.second }.toTypedArray(),
            )
        }
    }
    external fun durationMs(handle: Long): Long
    external fun positionMs(handle: Long): Long
    external fun bufferedPositionMs(handle: Long): Long

    /**
     * Evidence the video output is alive, for live-freeze detection: a counter that only moves
     * while mpv reports frames leaving the filter chain. Returns **-1 when the track has no video
     * at all**, so a radio station is distinguishable from a picture that died while audio
     * carried on advancing the playhead.
     */
    external fun videoFrameTicks(handle: Long): Long

    /**
     * mpv's VO-level counters, packed 32/32 into one JNI call. `estimated-vf-fps` (which feeds
     * [videoFrameTicks]) measures the filter chain, i.e. decoding; mpv has no true
     * presented-frames property, so these are the closest VO-level signals to "the picture
     * reached the screen". Snapshot diagnostics only for now.
     *
     * High 32 bits: `frame-drop-count` (frames the VO dropped). Low 32 bits:
     * `vo-delayed-frame-count` (mpv's delayed-vsync estimate). Both clamped non-negative in
     * the native bridges, so the packed value is never negative; 0 for a dead handle.
     */
    external fun voFrameStats(handle: Long): Long
    external fun isLoading(handle: Long): Boolean
    external fun isEnded(handle: Long): Boolean
    /**
     * The `mpv_end_file_reason` of the last END_FILE since the last START_FILE, or -1
     * ([MpvEndFileReason.NONE]). A failed open leaves mpv idle with `eof-reached` unavailable, so
     * [isEnded] alone never reports it.
     */
    external fun endFileReason(handle: Long): Int
    external fun isPaused(handle: Long): Boolean
    external fun speed(handle: Long): Float
    external fun audioTracksJson(handle: Long): String
    /** `PlayerStreamInfoPayload` JSON for the stream info overlay; `""` when nothing is playing. */
    external fun streamInfoJson(handle: Long): String
    external fun subtitleTracksJson(handle: Long): String
    external fun stringProperty(handle: Long, name: String): String
    external fun selectAudioTrack(handle: Long, trackId: Int)
    external fun setAudioLanguages(handle: Long, languages: String)
    external fun selectSubtitleTrack(handle: Long, trackId: Int)
    external fun addSubtitleUrl(handle: Long, url: String)
    external fun clearExternalSubtitles(handle: Long)
    external fun clearExternalSubtitlesAndSelect(handle: Long, trackId: Int)
    external fun applyWindowChrome(
        windowHwnd: Long,
        darkMode: Boolean,
        captionColorRgb: Int,
        borderColorRgb: Int,
        textColorRgb: Int,
    )
    external fun setWindowBorderlessFullscreen(
        windowHwnd: Long,
        fullscreen: Boolean,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    )
    external fun setMacosWindowFullscreen(windowViewPtr: Long, fullscreen: Boolean)

    external fun setSubtitleVisible(handle: Long, visible: Boolean)
    external fun setSubtitleDelayMs(handle: Long, delayMs: Int)
    external fun applySubtitleStyle(
        handle: Long,
        textColor: String,
        backgroundColor: String,
        outlineColor: String,
        outlineSize: Float,
        bold: Boolean,
        fontSize: Float,
        subPos: Int,
        useLibass: Boolean,
        stripSdh: Boolean,
    )
    external fun setSubtitleAppearance(
        handle: Long,
        font: String,
        fontsDir: String,
        shadowColor: String,
        shadowOffset: Float,
        shadowBlur: Float,
    )
    external fun warmupWebView2(controlsPageUrl: String): Boolean
    external fun shutdownWebView2Warmup()
    external fun setWindowsDisplaySleepInhibited(inhibited: Boolean): Boolean

    val controlsPageUrl: String by lazy {
        ensureLoaded()
        controlsPageAssets.url
    }
    private val controlsPageAssets: ControlsPageAssets by lazy { exportControlsPageAssets() }

    fun preloadAsync() {
        if (!preloadStarted.compareAndSet(false, true)) return
        Thread {
            val controlsPage = runCatching { controlsPageAssets }
                .getOrNull()
                ?: return@Thread
            // Linux warms the WebKitGTK engine through the same entry point
            // (the bridge maps warmupWebView2 to a hidden WebKitGTK view).
            if (DesktopHostOs.current == DesktopHostOs.WINDOWS ||
                DesktopHostOs.current == DesktopHostOs.LINUX
            ) {
                runCatching { warmupWebView2(controlsPage.url) }
            }
            if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                runCatching { shutdownWebView2Warmup() }
            }
        }.apply {
            name = "nuvio-native-player-preload"
            isDaemon = true
            start()
        }
        if (DesktopHostOs.current == DesktopHostOs.LINUX) {
            Runtime.getRuntime().addShutdownHook(
                Thread {
                    runCatching { shutdownWebView2Warmup() }
                }.apply {
                    name = "nuvio-webview2-warmup-shutdown"
                }
            )
        }
    }

    private fun loadNativeLibrary() {
        val platform = DesktopHostOs.current
        require(
            platform == DesktopHostOs.MACOS ||
                platform == DesktopHostOs.WINDOWS ||
                platform == DesktopHostOs.LINUX
        ) {
            "Native desktop playback is not implemented for $platform yet."
        }

        val libraryName = nativeLibraryName(platform)
        val platformDir = nativeDirectoryName(platform)
        findPackagedApplicationLibrary(platformDir, libraryName)?.let { packagedLibrary ->
            loadNativeRuntimeDependencies(platform, packagedLibrary.parentFile)
            System.load(packagedLibrary.absolutePath)
            nativeLibraryDirectory = packagedLibrary.parentFile
            return
        }
        findLocalBuildLibrary(platformDir, libraryName)?.let { localLibrary ->
            copyLocalRuntimeResources(platformDir, localLibrary.parentFile)
            loadNativeRuntimeDependencies(platform, localLibrary.parentFile)
            System.load(localLibrary.absolutePath)
            nativeLibraryDirectory = localLibrary.parentFile
            return
        }

        val resources = (listOf(libraryName) + bundledRuntimeResourceNames(platformDir))
            .mapNotNull { name ->
                NativePlayerBridge::class.java.getResource("/native/$platformDir/$name")?.let { url -> name to url }
            }
            .toMap()
        require(libraryName in resources) { "Missing native player resource: /native/$platformDir/$libraryName" }
        val directory = DesktopCache.installVersionedResources("native-player-bridge/$platformDir", resources).toFile()
        loadNativeRuntimeDependencies(platform, directory)
        System.load(directory.resolve(libraryName).absolutePath)
        nativeLibraryDirectory = directory
    }

    private fun findPackagedApplicationLibrary(platformDir: String, libraryName: String): File? {
        val resourcesDir = System.getProperty("compose.application.resources.dir")
            ?.takeIf(String::isNotBlank)
            ?.let(::File)
            ?: return null
        return resourcesDir.resolve("native/$platformDir/$libraryName").takeIf(File::isFile)
    }

    private fun loadNativeRuntimeDependencies(platform: DesktopHostOs, directory: File) {
        if (platform != DesktopHostOs.WINDOWS) return

        windowsNativeRuntimeDependencyNames.forEach { name ->
            val dependency = directory.resolve(name)
            if (dependency.exists()) {
                runCatching { System.load(dependency.absolutePath) }
                    .onFailure { error -> log.w(error) { "skipping runtime dependency $name" } }
            }
        }
    }

    private fun bundledRuntimeResourceNames(platformDir: String): List<String> {
        val indexResource = "/native/$platformDir/runtime-files.txt"
        val indexed = NativePlayerBridge::class.java.getResourceAsStream(indexResource)
            ?.bufferedReader()
            ?.useLines { lines ->
                lines.map(String::trim)
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList()
            }
            .orEmpty()
        if (indexed.isNotEmpty()) return indexed

        return when (platformDir) {
            "windows" -> listOf("libmpv-2.dll")
            else -> emptyList()
        }
    }

    private fun findLocalBuildLibrary(platformDir: String, libraryName: String): File? {
        val architectureDirectories = nativeArchitectureDirectoryNames(platformDir)
        val roots = listOf(
            File("composeApp/build/native/$platformDir"),
            File("build/native/$platformDir"),
        )
        val candidates = roots.map { it.resolve(libraryName) } + roots.flatMap { root ->
            architectureDirectories.map { architecture -> root.resolve(architecture).resolve(libraryName) }
        }
        return candidates.firstOrNull { it.exists() }
    }

    private fun nativeArchitectureDirectoryNames(platformDir: String): List<String> =
        when (platformDir) {
            "macos" -> when (System.getProperty("os.arch").lowercase()) {
                "aarch64", "arm64" -> listOf("arm64", "aarch64")
                "amd64", "x64", "x86_64" -> listOf("x86_64")
                else -> emptyList()
            }
            else -> emptyList()
        }

    private fun copyLocalRuntimeResources(platformDir: String, targetDir: File) {
        val runtimeRoots = listOf(
            File("composeApp/build/native/$platformDir-runtime"),
            File("build/native/$platformDir-runtime"),
        )
        val runtimeDirs = runtimeRoots.flatMap { root ->
            nativeArchitectureDirectoryNames(platformDir).map(root::resolve)
        } + runtimeRoots
        runtimeDirs.firstOrNull(File::isDirectory)
            ?.listFiles { file -> file.isFile }
            ?.forEach { runtimeFile ->
                val target = targetDir.resolve(runtimeFile.name)
                if (runtimeFile.absolutePath != target.absolutePath) {
                    runCatching { runtimeFile.copyTo(target, overwrite = true) }
                }
            }
    }

    private fun nativeDirectoryName(platform: DesktopHostOs): String =
        when (platform) {
            DesktopHostOs.MACOS -> "macos"
            DesktopHostOs.WINDOWS -> "windows"
            DesktopHostOs.LINUX -> "linux"
            DesktopHostOs.UNKNOWN -> "unknown"
        }

    private fun nativeLibraryName(platform: DesktopHostOs): String =
        when (platform) {
            DesktopHostOs.MACOS -> "libplayer_bridge.dylib"
            DesktopHostOs.WINDOWS -> "player_bridge.dll"
            DesktopHostOs.LINUX -> "libplayer_bridge.so"
            DesktopHostOs.UNKNOWN -> "player_bridge"
        }

    private fun exportControlsPageAssets(): ControlsPageAssets {
        val files = linkedMapOf(
            "controls.html" to readResourceBytes("/player-ui/controls.html"),
            "controls.css" to readTextResource("/player-ui/controls.css")
                .replace("/* __NUVIO_PLAYER_FONT_FACES__ */", nativePlayerFontFaces())
                .toByteArray(Charsets.UTF_8),
            "controls.js" to readResourceBytes("/player-ui/controls.js"),
            "party.css" to readResourceBytes("/player-ui/party.css"),
            "party.js" to readResourceBytes("/player-ui/party.js"),
            "loading-indicator.js" to readResourceBytes("/player-ui/loading-indicator.js"),
            "fonts/jetbrains_sans_regular.ttf" to readResourceBytes(
                "/composeResources/nuvio.composeapp.generated.resources/font/jetbrains_sans_regular.ttf",
            ),
            "fonts/jetbrains_sans_semibold.ttf" to readResourceBytes(
                "/composeResources/nuvio.composeapp.generated.resources/font/jetbrains_sans_semibold.ttf",
            ),
            "fonts/jetbrains_sans_bold.ttf" to readResourceBytes(
                "/composeResources/nuvio.composeapp.generated.resources/font/jetbrains_sans_bold.ttf",
            ),
        )
        val root = DesktopCache.installVersionedFiles("player-ui", files).toFile()
        return ControlsPageAssets(
            url = root.resolve("controls.html").toURI().toASCIIString(),
        )
    }

    private fun nativePlayerFontFaces(): String =
        """
            @font-face {
              font-family: "Nuvio JetBrains Sans";
              src: url("fonts/jetbrains_sans_regular.ttf") format("truetype");
              font-weight: 400;
              font-style: normal;
              font-display: block;
            }
            @font-face {
              font-family: "Nuvio JetBrains Sans";
              src: url("fonts/jetbrains_sans_semibold.ttf") format("truetype");
              font-weight: 600;
              font-style: normal;
              font-display: block;
            }
            @font-face {
              font-family: "Nuvio JetBrains Sans";
              src: url("fonts/jetbrains_sans_bold.ttf") format("truetype");
              font-weight: 700 900;
              font-style: normal;
              font-display: block;
            }
        """.trimIndent()

    private fun readTextResource(resource: String): String =
        readResourceBytes(resource).toString(Charsets.UTF_8)

    private fun readResourceBytes(resource: String): ByteArray =
        resourceBytesOrNull(resource) ?: error("Missing native player resource: $resource")

    private fun resourceBytesOrNull(resource: String): ByteArray? =
        NativePlayerBridge::class.java.getResourceAsStream(resource)?.use { it.readBytes() }

    private data class ControlsPageAssets(
        val url: String,
    )
}

internal fun preloadNativePlayerBridgeAsync() {
    if (DesktopHostOs.current == DesktopHostOs.MACOS ||
        DesktopHostOs.current == DesktopHostOs.WINDOWS ||
        DesktopHostOs.current == DesktopHostOs.LINUX
    ) {
        runCatching {
            NativePlayerBridge.preloadAsync()
        }
    }
}
