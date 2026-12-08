package com.nuvio.app.features.assistant.api

import com.nuvio.app.core.contracts.AssistantPanelHost
import kotlinx.coroutines.flow.StateFlow

/**
 * Builds Tuvora Assistant for this platform, or null where it is not shipped from this repo. Called once from the
 * composition root (`FeatureWiring.kt`), which supplies the app-side facts as plain values so the feature names no
 * foreign object.
 *
 * Desktop: the side panel (PATTERN §4.2). Android and iOS in this repo: null — NuvioDesktop's mobile targets are not
 * built or shipped; the phone apps get the assistant from NuvioMobile.
 */
expect fun createPlatformAssistant(
    activeProfile: StateFlow<AssistantProfile?>,
    refreshSurface: (String) -> Unit,
    session: TuvoraSessionPort,
    deviceData: AssistantDeviceDataPort,
    tvRelay: TvPairingRelayPort,
): AssistantPanelHost?
