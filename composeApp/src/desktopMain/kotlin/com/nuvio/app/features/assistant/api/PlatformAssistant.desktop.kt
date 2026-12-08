package com.nuvio.app.features.assistant.api

import com.nuvio.app.core.contracts.AssistantPanelHost
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.assistant.connection.api.createDesktopChatGptConnection
import com.nuvio.app.features.assistant.connection.api.createDesktopTvAuthorizer
import com.nuvio.app.features.assistant.connection.internal.JvmPairingCrypto
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectController
import com.nuvio.app.features.assistant.internal.DesktopAssistantPrefs
import com.nuvio.app.features.assistant.internal.DesktopChatHistoryStore
import com.nuvio.app.features.assistant.internal.TurnContextPolicy
import com.nuvio.app.features.assistant.internal.device.DeviceToolRunner
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.endpoint.KtorAssistantTools
import com.nuvio.app.features.assistant.internal.ui.AssistantPanelHostImpl
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import java.nio.file.Path
import java.util.UUID

/** Desktop: the side panel (PATTERN §4.2). Chats and the ChatGPT sign-in live in the app's private data dir. */
actual fun createPlatformAssistant(
    activeProfile: StateFlow<AssistantProfile?>,
    refreshSurface: (String) -> Unit,
    session: TuvoraSessionPort,
    deviceData: AssistantDeviceDataPort,
    tvRelay: TvPairingRelayPort,
): AssistantPanelHost? {
    val dataDir: Path = DesktopStorage.rootDir
    val http = HttpClient(CIO) {
        engine { requestTimeout = 0 }
        install(HttpTimeout) { connectTimeoutMillis = 30_000 }
        expectSuccess = false
    }
    val host = object : AssistantHostPort {
        override val activeProfile = activeProfile
        override fun refreshSurface(surface: String) = refreshSurface(surface)
        override fun openInBrowser(url: String) = openInSystemBrowser(url)
        // The JVM's default locale is the OS's region setting (macOS Region, Windows Region, LANG on Linux).
        override fun regionCode(): String? = java.util.Locale.getDefault().country
    }
    val zone = { kotlinx.datetime.TimeZone.currentSystemDefault() }
    val deviceTools = DeviceToolRunner(
        data = deviceData,
        nowMs = System::currentTimeMillis,
        zone = zone,
        currentYear = { java.time.LocalDate.now().year },
        today = { java.time.LocalDate.now().toString() },
        region = { TurnContextPolicy.regionFromLocale(host.regionCode()) },
    )
    // F17: "Sign in to Tuvora" (the gate, the failure card) closes the panel, then the shell opens Settings > Account.
    val signInRequests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val controller = AssistantChatController(
        connection = createDesktopChatGptConnection(dataDir),
        tools = KtorAssistantTools(http, session),
        history = DesktopChatHistoryStore(dataDir.resolve("assistant-chats")),
        host = host,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        nowMs = System::currentTimeMillis,
        hourOfDay = { java.time.LocalTime.now().hour },
        newChatId = { UUID.randomUUID().toString() },
        deviceTools = deviceTools,
        prefs = DesktopAssistantPrefs(dataDir.resolve("assistant-prefs.json")),
        onSignInToTuvora = { signInRequests.tryEmit(Unit) },
    )
    installToggleShortcut(controller::toggle)
    val tvConnect = TvConnectController(
        relay = tvRelay,
        authorizer = createDesktopTvAuthorizer(dataDir),
        crypto = JvmPairingCrypto(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        nowMs = System::currentTimeMillis,
    )
    return AssistantPanelHostImpl(controller, tvConnect, session.signedInToTuvora, signInRequests)
}

/**
 * Cmd+J (macOS) / Ctrl+J: open or close the panel from anywhere. An AWT dispatcher, like the app's Esc, because
 * Compose Desktop only delivers keys to the focused node. Process-lifetime: installed once, never removed.
 */
private fun installToggleShortcut(toggle: () -> Unit) {
    val mac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
    java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher { e ->
        val modifier = if (mac) e.isMetaDown else e.isControlDown
        if (e.id == java.awt.event.KeyEvent.KEY_PRESSED && e.keyCode == java.awt.event.KeyEvent.VK_J && modifier && !e.isShiftDown && !e.isAltDown) {
            javax.swing.SwingUtilities.invokeLater(toggle)
            true
        } else {
            false
        }
    }
}

internal fun openInSystemBrowser(url: String) {
    if (!url.startsWith("https://")) return
    runCatching {
        val desktop = java.awt.Desktop.getDesktop()
        if (desktop.isSupported(java.awt.Desktop.Action.BROWSE)) desktop.browse(java.net.URI(url))
    }
}

