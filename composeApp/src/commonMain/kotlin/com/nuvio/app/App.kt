package com.nuvio.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.setSingletonImageLoaderFactory
import coil3.request.CachePolicy
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import com.nuvio.app.controller.ControllerManager
import com.nuvio.app.controller.LocalIsControllerNavigationActive
import com.nuvio.app.core.poster.CustomPosterFallbackInterceptor
import com.nuvio.app.core.ui.CardDepthStyleRepository
import com.nuvio.app.core.ui.LocalCardDepthStyleUiState
import com.nuvio.app.core.ui.LocalPosterCardStyleUiState
import com.nuvio.app.core.ui.NativeProfileSwitcherController
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PosterCardStyleRepository
import com.nuvio.app.core.ui.nuvioTrackFocusPresence
import com.nuvio.app.core.ui.PlatformKeyboardNavigationHost
import com.nuvio.app.core.ui.addPlatformDecoders
import com.nuvio.app.core.ui.configurePlatformImageLoader
import com.nuvio.app.core.ui.desktopUiScaleForWindow
import com.nuvio.app.core.ui.platformProvidesImageLoader
import com.nuvio.app.core.ui.rememberFocusBringIntoViewSpec
import com.nuvio.app.features.servers.plex.PlexArtworkInterceptor
import com.nuvio.app.features.servers.silo.SiloArtworkInterceptor
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.TabsRoute

fun disposeRoute(route: AppRoute) {
    disposeRouteResources(route)
}

@OptIn(ExperimentalCoilApi::class)
@Composable
@Preview
fun App(
    initialTab: AppScreenTab = AppScreenTab.Home,
    initialRoute: AppRoute = TabsRoute,
    useNativeNavigation: Boolean = false,
    useNativeTabBar: Boolean = false,
    useTabletFloatingTabBar: Boolean = false,
    ownsAppRuntime: Boolean = true,
    bypassAppGate: Boolean = false,
    onNavigate: ((AppRoute, launchSingleTop: Boolean) -> Unit)? = null,
    onGoBack: (() -> Unit)? = null,
    onReplace: ((AppRoute) -> Unit)? = null,
    onActivate: ((AppScreenTab) -> Unit)? = null,
    onAppReady: ((Boolean) -> Unit)? = null,
    onTabTitles: ((home: String, search: String, library: String, iptv: String, sports: String, profile: String, switchProfile: String, addProfile: String) -> Unit)? = null,
    nativeProfileSwitcherController: NativeProfileSwitcherController? = null,
    appGateController: AppGateController? = null,
) {
    remember { com.nuvio.app.core.ui.ComposeLayoutFlags.apply() }
    AppEnvironment {
        AppGate(
            initialTab = initialTab,
            initialRoute = initialRoute,
            useNativeNavigation = useNativeNavigation,
            useNativeTabBar = useNativeTabBar,
            useTabletFloatingTabBar = useTabletFloatingTabBar,
            ownsAppRuntime = ownsAppRuntime,
            bypassAppGate = bypassAppGate,
            renderMainContent = true,
            onNavigate = onNavigate,
            onGoBack = onGoBack,
            onReplace = onReplace,
            onActivate = onActivate,
            onAppReady = onAppReady,
            onMainContentMountChanged = null,
            onMainContentVisibleChanged = null,
            onTabTitles = onTabTitles,
            nativeProfileSwitcherController = nativeProfileSwitcherController,
            appGateController = appGateController,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppEnvironment(content: @Composable () -> Unit) {
    if (!platformProvidesImageLoader) {
        setSingletonImageLoaderFactory { context -> buildAppImageLoader(context) }
    }
    val selectedTheme by remember {
        ThemeSettingsRepository.ensureLoaded()
        ThemeSettingsRepository.selectedTheme
    }.collectAsStateWithLifecycle()
    val amoledEnabled by remember {
        ThemeSettingsRepository.amoledEnabled
    }.collectAsStateWithLifecycle()

    val customThemeColors by ThemeSettingsRepository.customThemeColors.collectAsStateWithLifecycle()
    val posterCardStyleUiState by remember {
        PosterCardStyleRepository.ensureLoaded()
        PosterCardStyleRepository.uiState
    }.collectAsState()
    val cardDepthStyleUiState by remember {
        CardDepthStyleRepository.ensureLoaded()
        CardDepthStyleRepository.uiState
    }.collectAsState()
    val isControllerNavigationActive by ControllerManager.isNavigationActive.collectAsState()

    BoxWithConstraints(modifier = Modifier.fillMaxSize().nuvioTrackFocusPresence()) {
        NuvioTheme(
            appTheme = selectedTheme,
            amoled = amoledEnabled,
            customThemeColors = customThemeColors,
            desktopUiScale = desktopUiScaleForWindow(maxWidth.value, maxHeight.value),
        ) {
            CompositionLocalProvider(
                LocalPosterCardStyleUiState provides posterCardStyleUiState,
                LocalCardDepthStyleUiState provides cardDepthStyleUiState,
                LocalIsControllerNavigationActive provides isControllerNavigationActive,
                LocalBringIntoViewSpec provides rememberFocusBringIntoViewSpec(),
            ) {
                PlatformKeyboardNavigationHost()
                content()
            }
        }
    }
}

/**
 * What every platform's loader carries before its network fetcher: the custom-poster fallback, SVG decoding and artwork of
 * a pinned (self-signed) media server through the pinned client (other hosts fall through). Coil keeps only the LAST
 * `components {}` set on a builder, so a platform hook that sets its own registry (Android, Desktop) must call this too -
 * otherwise these are silently dropped (AppImageLoaderWiringTest builds the real loader and asserts all three).
 */
internal fun coil3.ComponentRegistry.Builder.addSharedImageComponents() {
    add(CustomPosterFallbackInterceptor())
    add(PlexArtworkInterceptor())
    add(SiloArtworkInterceptor())
    addPlatformDecoders() // before SvgDecoder: desktop's SvgEmbeddedImageDecoder must claim SVGs with embedded images first
    add(SvgDecoder.Factory())
    add(com.nuvio.app.features.servers.PinnedServerImageFetcherFactory())
}

/**
 * The app's one Coil [ImageLoader]: used by the composable factory in [AppEnvironment] or, on Android,
 * by `NuvioApplication` (which implements `SingletonImageLoader.Factory` so the loader exists before
 * Coil's first request). Fork: the platform hook takes the context (IPv4-first fetcher + memory-tier
 * cap on Android/iOS), and a HubTrace listener diagnoses poster loads in debug builds.
 */
internal fun buildAppImageLoader(context: coil3.PlatformContext): ImageLoader =
    ImageLoader.Builder(context)
        .crossfade(true)
        .diskCachePolicy(CachePolicy.ENABLED)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .components {
            addSharedImageComponents()
            add(
                coil3.network.ktor3.KtorNetworkFetcherFactory(
                    cacheStrategy = { coil3.network.cachecontrol.CacheControlCacheStrategy() },
                ),
            )
        }
        // TEMPORARY field diagnosis (HubTrace): is a poster request even ISSUED, does it hit
        // the memory/disk cache, how long does the network leg take, and does it fail? No-op
        // unless HubTrace.enabled (debug builds only).
        .eventListener(object : coil3.EventListener() {
            private val startedAt = mutableMapOf<String, Long>()
            private fun key(request: coil3.request.ImageRequest) = request.data.toString().takeLast(60)
            override fun onStart(request: coil3.request.ImageRequest) {
                if (!com.nuvio.app.core.diag.HubTrace.enabled) return
                startedAt[key(request)] = com.nuvio.app.features.trakt.TraktPlatformClock.nowEpochMs()
                com.nuvio.app.core.diag.HubTrace.log("image", "start") { key(request) }
            }
            override fun onSuccess(request: coil3.request.ImageRequest, result: coil3.request.SuccessResult) {
                if (!com.nuvio.app.core.diag.HubTrace.enabled) return
                val k = key(request)
                val t0 = startedAt.remove(k)
                com.nuvio.app.core.diag.HubTrace.log("image", "success") {
                    "src=${result.dataSource} took=${t0?.let { com.nuvio.app.features.trakt.TraktPlatformClock.nowEpochMs() - it }}ms $k"
                }
            }
            override fun onError(request: coil3.request.ImageRequest, result: coil3.request.ErrorResult) {
                if (!com.nuvio.app.core.diag.HubTrace.enabled) return
                val k = key(request)
                val t0 = startedAt.remove(k)
                com.nuvio.app.core.diag.HubTrace.log("image", "ERROR") {
                    "after=${t0?.let { com.nuvio.app.features.trakt.TraktPlatformClock.nowEpochMs() - it }}ms err=${result.throwable::class.simpleName}: ${result.throwable.message?.take(120)} $k"
                }
            }
            override fun onCancel(request: coil3.request.ImageRequest) {
                if (!com.nuvio.app.core.diag.HubTrace.enabled) return
                com.nuvio.app.core.diag.HubTrace.log("image", "cancel") { key(request) }
            }
        })
        .configurePlatformImageLoader(context)
        .build()
