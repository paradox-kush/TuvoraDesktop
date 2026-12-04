package com.nuvio.app.features.assistant.api

import kotlinx.coroutines.flow.StateFlow

/**
 * Port: what the assistant needs from the app around it, provided at the composition root (`FeatureWiring.kt`), so
 * the feature names no foreign object. Each platform feeds it honestly; nothing here is a fake of another OS.
 */
interface AssistantHostPort {
    /** The active Tuvora profile; chats are kept per profile (D41). Null before a profile is chosen. */
    val activeProfile: StateFlow<AssistantProfile?>

    /**
     * AppliedSurfaceRefresh (PATTERN §3.0): pull ONE sync surface for the active profile, once, right after an apply
     * confirmed — so the screen behind the panel changes in place without waiting for Realtime. Never a poll.
     */
    fun refreshSurface(surface: String)

    /** The system browser (Manage usage, See ChatGPT plans). */
    fun openInBrowser(url: String)
}

data class AssistantProfile(val id: String, val name: String)

/** Port: the app's own Tuvora session, for `/api/assistant/tools`. */
interface TuvoraSessionPort {
    /** The signed-in, non-anonymous access token on the hosted backend; null when there is none. */
    suspend fun accessToken(): String?

    /** One refresh of the Supabase session after a 401. True when a new token is in place. */
    suspend fun refresh(): Boolean

    /** `https://tuvora.co` in release builds (a debug build may point at a local nuvio-web). */
    fun webBaseUrl(): String
}
