package com.nuvio.app

import com.nuvio.app.features.settings.AppIconRepository

import com.nuvio.app.features.autosync.AutoSyncPreferencesDesktop
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.configureSwingGlobalsForCompose
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.contracts.MemoryPortAccess
import com.nuvio.app.core.contracts.MemoryTierPolicy
import com.nuvio.app.core.deeplink.handleAppUrl
import com.nuvio.app.core.diagnostics.SentryInitializer
import com.nuvio.app.core.storage.DesktopJnaBootstrap
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.ProvideDesktopWindowInsets
import com.nuvio.app.core.ui.platformTouchScroll
import com.nuvio.app.features.discordrpc.DiscordPresenceManager
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.plugins.configureDesktopQuickJsLibrary
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.desktop.DesktopAppFullscreenController
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.DesktopWindowGeometry
import com.nuvio.app.features.player.desktop.DesktopWindowModeStorage
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.player.desktop.applyNativeDesktopWindowChrome
import com.nuvio.app.features.player.desktop.configureMacosWindowBeforePeer
import com.nuvio.app.features.player.desktop.installDesktopAppFullscreenShortcuts
import com.nuvio.app.features.player.desktop.macosTitleBarDoubleClick
import com.nuvio.app.features.player.desktop.MacosAppMenuBar
import com.nuvio.app.features.player.desktop.preloadNativePlayerBridgeAsync
import com.nuvio.app.features.player.desktop.registerDesktopAppFullscreenToggle
import com.nuvio.app.features.player.desktop.trackMaximizedBoundsForCurrentScreen
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.applyDesktopRendererPreference
import java.awt.Desktop
import java.awt.Color as AwtColor
import javax.swing.JComponent

private val NuvioDesktopNativeBackground = AwtColor(0x0D, 0x0D, 0x0D)
private const val NuvioDesktopIconPath = "icons/tuvora-app-icon.png"
private const val MacosDarkAquaAppearance = "NSAppearanceNameDarkAqua"

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    // On Linux, initialize GTK BEFORE AWT/Compose/Skia to prevent GdkDisplayManager
    // type registration conflict (Skiko partially loads GDK without full GTK init).
    if (System.getProperty("os.name", "").lowercase().contains("linux")) {
        runCatching { NativePlayerBridge.initGtkEarly() }
    }
    // Telemetry v2: first of all, so the uncaught-exception handler covers every later crash.
    com.nuvio.app.core.telemetry.internal.DesktopTelemetry.start()
    // Feature-contribution bootstrap (once per process — see FeatureWiring.kt).
    registerFeatureContributions()
    // Resolve the app-wide memory tier once (desktop is always HIGH — bounded by -Xmx1g and the
    // Skiko GPU cache cap), before anything sizes a cache from it.
    MemoryPortAccess.current().setBaseTier(MemoryTierPolicy.desktopTier())
    // Live pause sizes mpv's back buffer from the memory the machine really has (the JVM heap cap says nothing about it).
    com.nuvio.app.core.contracts.HostMemoryFacts.register(
        com.nuvio.app.features.player.desktop.DesktopPhysicalMemory::bytes,
    )
    // Desktop has no headless worker entry, so every process start is a UI launch: take the decision
    // AND open the UI-launch attempt together (markUiLaunchStarted decides first). In safe mode the
    // resolver warm-up withholds its heavy builds. The desktop store is self-resolving (no init).
    com.nuvio.app.core.journal.StartupJournal.markUiLaunchStarted()
    DesktopReliabilityReporter.start()
    applyDesktopRendererPreference()
    SentryInitializer.start()
    // Windows: a graphics-library load failure (e.g. Windows 8.1, TUVORA-DESKTOP-1) is reported, explained,
    // and ends the process here, before any service starts in a process that can never show a window.
    preflightGraphicsLibrary()
    // Outermost uncaught handler: after the reporters above have recorded an OutOfMemoryError or a stranded
    // Compose layout, close the app with a message instead of leaving a window that can no longer run
    // (TUVORA-DESKTOP-3).
    DesktopFatalErrorExit.install()
    DesktopJnaBootstrap.configure()
    configureDesktopQuickJsLibrary()
    configureDesktopChrome()
    configureLinuxSwingGlobalsBeforeAwt()
    installDesktopOpenUriHandler()
    // Before the menu bar measures its labels: a Mac that lost Java's own fonts crashed there on every
    // launch (TUVORA-DESKTOP-A).
    if (DesktopHostOs.current == DesktopHostOs.MACOS) reportMissingFonts(MacLogicalFonts.repairIfMissing())
    // Windows/Linux: make tuvora:// resolve to this app (macOS declares it in Info.plist). Best effort, off-thread.
    DesktopUrlSchemeRegistration.registerBestEffort()
    handleDesktopLaunchArgs(args)
    preloadNativePlayerBridgeAsync()
    // External-player discovery (PATH, app folders, registry, .desktop files) once, off Main, before the
    // first composition asks for it (ExternalPlayerPlatform caches the result).
    Thread({ runCatching { com.nuvio.app.features.player.ExternalPlayerPlatform.preload() } }, "player-discovery")
        .apply { isDaemon = true }
        .start()
    // Load cached profile data synchronously so the profile color is available
    // on the very first Compose frame (matching Android's SharedPreferences behavior).
    ProfileRepository.loadCachedProfiles()
    AppIconRepository.ensureLoaded()
    AutoSyncPreferencesDesktop.initialize()
    DiscordPresenceManager.start()
    // Recordings (desktop records while the app is open): recover, re-arm and fire overdue, off the main thread.
    startFeatureServices()

    application {
        val smokePlayerUrl = (
            System.getProperty("nuvio.desktop.smokePlayerUrl")
                ?: System.getenv("NUVIO_DESKTOP_SMOKE_PLAYER_URL")
            )
            ?.takeIf { it.isNotBlank() }
        val wasFullscreenOnLastExit = remember { DesktopWindowModeStorage.loadWasFullscreen() }
        val wasMaximizedOnLastExit = remember { DesktopWindowModeStorage.loadWasMaximized() }
        val savedGeometry = remember { DesktopWindowModeStorage.loadWindowedGeometry() }
        val restoresMaximizedWindowPlacement = DesktopHostOs.current != DesktopHostOs.MACOS
        val windowedPlacement = if (restoresMaximizedWindowPlacement && (wasMaximizedOnLastExit != false || savedGeometry == null)) {
            WindowPlacement.Maximized
        } else {
            WindowPlacement.Floating
        }
        val initialPlacement = if (wasFullscreenOnLastExit && DesktopHostOs.current != DesktopHostOs.WINDOWS) {
            WindowPlacement.Fullscreen
        } else {
            windowedPlacement
        }
        val windowState = rememberWindowState(
            width = savedGeometry?.width?.dp ?: 1280.dp,
            height = savedGeometry?.height?.dp ?: 820.dp,
            position = savedGeometry?.let { WindowPosition.Absolute(x = it.x.dp, y = it.y.dp) }
                ?: WindowPosition.PlatformDefault,
            // Windows fullscreen is emulated natively (see DesktopAppFullscreenController)
            // rather than driven by WindowPlacement, so it's restored separately below.
            placement = initialPlacement,
        )
        val fullscreenController = remember { DesktopAppFullscreenController(windowedPlacement) }
        val closeApplication = {
            P2pStreamingEngine.shutdown()
            DiscordPresenceManager.shutdown()
            DesktopAppScope.close() // ends the recording timers and any running capture
            SentryInitializer.close()
            exitApplication()
        }

        SwingWindow(
            onCloseRequest = closeApplication,
            title = if (smokePlayerUrl == null) "Tuvora" else "Tuvora Player Smoke",
            state = windowState,
            icon = painterResource(NuvioDesktopIconPath),
            init = ::configureMacosWindowBeforePeer,
        ) {
            MacosAppMenuBar(
                onCloseRequest = closeApplication,
                onMinimizeRequest = { windowState.isMinimized = true },
            )
            SideEffect {
                window.background = NuvioDesktopNativeBackground
                window.rootPane.background = NuvioDesktopNativeBackground
                window.contentPane.background = NuvioDesktopNativeBackground
                (window.contentPane as? JComponent)?.isOpaque = true
            }

            LaunchedEffect(window) {
                applyNativeDesktopWindowChrome(window)
                installLinuxExtendedMouseButtons()
                installWindowsTouchScroll()
                // A busy Windows clipboard must never crash the app (TUVORA-DESKTOP-8).
                ClipboardBusyUncaughtGuard.installOnEventThread()
                // Windows fullscreen is emulated natively and isn't reflected by
                // WindowPlacement, so it must be re-applied once the window peer exists.
                fullscreenController.applyRestoredFullscreenState(window, windowState, wasFullscreenOnLastExit)
            }
            LaunchedEffect(windowState) {
                // Covers OS-driven placement changes too (e.g. the native macOS
                // green-button fullscreen toggle), not just our own shortcuts.
                if (DesktopHostOs.current != DesktopHostOs.WINDOWS) {
                    snapshotFlow { windowState.placement }
                        .collect { placement ->
                            DesktopWindowModeStorage.saveWasFullscreen(placement == WindowPlacement.Fullscreen)
                        }
                }
            }
            LaunchedEffect(windowState) {
                // Only persist geometry while windowed: fullscreen/native-Windows-fullscreen
                // coordinates aren't a meaningful "windowed position" to restore later.
                snapshotFlow {
                    if (windowState.isMinimized) null else Triple(windowState.placement, windowState.position, windowState.size)
                }.collect { geometry ->
                    val (placement, position, size) = geometry ?: return@collect
                    if (fullscreenController.isFullscreen(window, windowState)) return@collect
                    if (restoresMaximizedWindowPlacement) {
                        DesktopWindowModeStorage.saveWasMaximized(placement == WindowPlacement.Maximized)
                    }
                    if (placement == WindowPlacement.Floating && position.isSpecified) {
                        DesktopWindowModeStorage.saveWindowedGeometry(
                            DesktopWindowGeometry(
                                x = position.x.value,
                                y = position.y.value,
                                width = size.width.value,
                                height = size.height.value,
                            ),
                        )
                    }
                }
            }
            // Sports alerts keep running while the window is on screen, even unfocused (see AppWindowPresence).
            TrackAppWindowPresence(windowState)
            DisposableEffect(window, windowState) {
                val unregisterFullscreenToggle = registerDesktopAppFullscreenToggle(
                    handler = { targetWindow ->
                        if (targetWindow == null || targetWindow === window) {
                            fullscreenController.toggle(window, windowState)
                            DesktopWindowModeStorage.saveWasFullscreen(
                                fullscreenController.isFullscreen(window, windowState),
                            )
                        }
                    },
                    isFullscreen = { targetWindow ->
                        (targetWindow == null || targetWindow === window) &&
                            fullscreenController.isFullscreen(window, windowState)
                    },
                )
                val uninstallFullscreenShortcuts = installDesktopAppFullscreenShortcuts(window)
                val untrackMaximizedBounds = window.trackMaximizedBoundsForCurrentScreen()
                onDispose {
                    fullscreenController.dispose(window)
                    uninstallFullscreenShortcuts()
                    untrackMaximizedBounds()
                    unregisterFullscreenToggle()
                }
            }

            if (smokePlayerUrl == null) {
                installFeatures {
                    ClickableHandCursor(window)
                    ProvideFailSoftClipboard {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .platformTouchScroll()
                                .macosTitleBarDoubleClick(window = window, windowState = windowState),
                        ) {
                            ProvideDesktopWindowInsets(
                                isFullscreen = windowState.placement == WindowPlacement.Fullscreen,
                            ) {
                                MiddleClickAutoscroll { App() }
                            }
                        }
                    }
                }
            } else {
                // The player surface reads LocalNuvioPlatformDensity, which only
                // NuvioTheme provides — the bare smoke harness must supply it too.
                val smokeController = remember { arrayOfNulls<com.nuvio.app.features.player.PlayerEngineController>(1) }
                remember { DesktopSmokeHarness.prepare() }
                NuvioTheme {
                    PlatformPlayerSurface(
                        sourceUrl = smokePlayerUrl,
                        modifier = Modifier.fillMaxSize(),
                        onControllerReady = { smokeController[0] = it },
                        onSnapshot = { DesktopSmokeHarness.onSnapshot(it, smokeController[0]) },
                        onError = DesktopSmokeHarness::onError,
                    )
                }
            }
        }
    }
}

/** One line per affected launch, so Sentry shows whether the repair works on the Macs that need it. */
private fun reportMissingFonts(outcome: MacLogicalFonts.Outcome) {
    if (outcome == MacLogicalFonts.Outcome.HEALTHY || !io.sentry.Sentry.isEnabled()) return
    runCatching { io.sentry.Sentry.captureMessage("Java fonts missing on macOS: $outcome", io.sentry.SentryLevel.WARNING) }
}

private fun configureDesktopChrome() {
    if (System.getProperty("os.name").contains("mac", ignoreCase = true)) {
        System.setProperty("apple.awt.application.appearance", MacosDarkAquaAppearance)
        // AWT only installs a window's JMenuBar in the macOS screen menu bar when this is set
        // before AWT starts; otherwise it would be drawn inside our full-window-content window.
        System.setProperty("apple.laf.useScreenMenuBar", "true")
    }
}

// application {} applies Compose's Swing globals, which on Linux include Skiko's
// display-scale detection (it sets sun.java2d.uiScale). AWT reads that property
// once, when its graphics environment starts, and installDesktopOpenUriHandler()
// starts it before application {} runs, which left the UI at 1x on HiDPI Linux
// desktops (#514). Apply the globals before anything touches AWT.
@OptIn(ExperimentalComposeUiApi::class)
private fun configureLinuxSwingGlobalsBeforeAwt() {
    if (DesktopHostOs.current != DesktopHostOs.LINUX) return
    if (System.getProperty("compose.application.configure.swing.globals") != "true") return
    // Skiko's detection overwrites sun.java2d.uiScale, so keep an explicitly
    // set scale (the documented #514 workaround) working by skipping it.
    configureSwingGlobalsForCompose(
        useAutoDpiOnLinux = System.getProperty("sun.java2d.uiScale") == null &&
            System.getProperty("skiko.linux.autodpi", "true") == "true",
    )
}

private fun installDesktopOpenUriHandler() {
    if (!Desktop.isDesktopSupported()) return
    val desktop = runCatching { Desktop.getDesktop() }.getOrNull() ?: return
    if (!desktop.isSupported(Desktop.Action.APP_OPEN_URI)) return

    runCatching {
        desktop.setOpenURIHandler { event ->
            event.uri
                ?.toString()
                ?.trim()
                ?.takeIf(::isDesktopAppUrl)
                ?.let(::handleAppUrl)
        }
    }
}

private fun handleDesktopLaunchArgs(args: Array<String>) {
    args.asSequence()
        .map(String::trim)
        .filter(::isDesktopAppUrl)
        .forEach(::handleAppUrl)
}

private fun isDesktopAppUrl(value: String): Boolean =
    value.startsWith("nuvio://", ignoreCase = true) ||
        value.startsWith("stremio://", ignoreCase = true) ||
        // tuvora:// is the app scheme (the one desktop registers); nuvio:// is its exact alias for every route.
        value.startsWith("tuvora://", ignoreCase = true)
