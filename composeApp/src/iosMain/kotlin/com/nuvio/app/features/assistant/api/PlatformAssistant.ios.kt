package com.nuvio.app.features.assistant.api

import com.nuvio.app.core.contracts.AssistantPanelHost
import kotlinx.coroutines.flow.StateFlow

/** Not shipped from this repo: the phone apps get the assistant from NuvioMobile. */
actual fun createPlatformAssistant(
    activeProfile: StateFlow<AssistantProfile?>,
    refreshSurface: (String) -> Unit,
    session: TuvoraSessionPort,
    deviceData: AssistantDeviceDataPort,
    tvRelay: TvPairingRelayPort,
): AssistantPanelHost? = null
