package com.nuvio.app.features.player.desktop

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPlaybackUserAgentTest {
    private val ua = DesktopPlaybackUserAgent

    @AfterTest
    fun clearHosts() {
        ua.clearFallbackUserAgentHostsForTest()
    }

    @Test
    fun addsBrowserUserAgentWhenAddonSendsNone() {
        val headers = ua.withDefaultUserAgent(mapOf("Referer" to "https://example.com/"))

        assertEquals(DesktopPlaybackUserAgent.DEFAULT_USER_AGENT, headers["User-Agent"])
        assertEquals("https://example.com/", headers["Referer"])
    }

    @Test
    fun keepsAddonUserAgentInAnyCase() {
        val headers = ua.withDefaultUserAgent(mapOf("user-agent" to "AddonAgent/1.0"))

        assertEquals(mapOf("user-agent" to "AddonAgent/1.0"), headers)
    }

    @Test
    fun retriesBrowserUserAgentOnceWithFallbackOn403And428() {
        val requested = ua.withDefaultUserAgent(mapOf("Referer" to "https://example.com/"))

        listOf(403, 428).forEach { status ->
            val retry = ua.retryHeaders(status, requested, requested, fallbackFromHostCache = false, alreadyRetried = false)
            assertEquals("TuvoraPlayer/1.0", retry?.get("User-Agent"))
            assertEquals("https://example.com/", retry?.get("Referer"))
        }
        assertNull(ua.retryHeaders(403, requested, requested, fallbackFromHostCache = false, alreadyRetried = true))
        assertNull(ua.retryHeaders(404, requested, requested, fallbackFromHostCache = false, alreadyRetried = false))
        assertNull(ua.retryHeaders(null, requested, requested, fallbackFromHostCache = false, alreadyRetried = false))
    }

    @Test
    fun doesNotRetryNonBrowserUserAgent() {
        val requested = mapOf("User-Agent" to "Lavf/60.3.100")

        assertNull(ua.retryHeaders(403, requested, requested, fallbackFromHostCache = false, alreadyRetried = false))
    }

    @Test
    fun cachedHostRejectingFallbackRetriesWithRequestedHeaders() {
        val requested = ua.withDefaultUserAgent(emptyMap())
        val sent = ua.withFallbackUserAgent(requested)

        val retry = ua.retryHeaders(428, sent, requested, fallbackFromHostCache = true, alreadyRetried = false)

        assertEquals(requested, retry)
    }

    @Test
    fun remembersAndForgetsFallbackHosts() {
        val url = "https://CDN.example.com/video/master.m3u8?token=abc"
        val requested = ua.withDefaultUserAgent(emptyMap())

        assertFalse(ua.usesFallbackForHost(url, requested))
        ua.rememberFallbackUserAgentHost(url)
        assertTrue(ua.usesFallbackForHost("https://cdn.example.com/other.mp4", requested))
        assertFalse(ua.usesFallbackForHost(url, mapOf("User-Agent" to "Lavf/60.3.100")))
        ua.forgetFallbackUserAgentHost(url)
        assertFalse(ua.usesFallbackForHost(url, requested))
    }

    @Test
    fun neverRemembersLoopbackHosts() {
        ua.rememberFallbackUserAgentHost("http://127.0.0.1:11470/stream")

        assertFalse(ua.isFallbackUserAgentHost("http://127.0.0.1:11470/stream"))
    }

    @Test
    fun neverRetriesASingleUseLinkWithTheOtherUserAgent() {
        val requested = ua.withDefaultUserAgent(emptyMap())

        listOf(403, 428).forEach { status ->
            assertNull(
                ua.retryHeaders(
                    status,
                    requested,
                    requested,
                    fallbackFromHostCache = false,
                    alreadyRetried = false,
                    singleUseLink = true,
                ),
            )
        }
        val cached = ua.withFallbackUserAgent(requested)
        assertNull(ua.retryHeaders(403, cached, requested, fallbackFromHostCache = true, alreadyRetried = false, singleUseLink = true))
    }

    /** Same rule as TV's UserAgentFallbackPolicy: an IPTV panel host never gets a second request. */
    @Test
    fun neverRetriesAnIptvPanelHost() {
        val requested = ua.withDefaultUserAgent(emptyMap())
        val panels: (String) -> Boolean = { it == "panel.example.net" }

        assertNull(
            ua.retryHeaders(
                403, requested, requested, fallbackFromHostCache = false, alreadyRetried = false,
                url = "http://panel.example.net:8080/movie/u/p/1.mkv", isPanelHost = panels,
            ),
        )
        assertNotNull(
            ua.retryHeaders(
                403, requested, requested, fallbackFromHostCache = false, alreadyRetried = false,
                url = "https://cdn.example.com/video.mkv", isPanelHost = panels,
            ),
        )
    }

    /** A signed-in media server's 403 means "not signed in": a second request cannot help. */
    @Test
    fun neverRetriesASignedInMediaServer() {
        listOf("Authorization", "X-Emby-Authorization", "X-Plex-Token").forEach { header ->
            val requested = ua.withDefaultUserAgent(mapOf(header to "secret"))
            assertNull(
                ua.retryHeaders(403, requested, requested, fallbackFromHostCache = false, alreadyRetried = false),
                header,
            )
        }
    }

    /** Sync 18 owner rule: an IPTV source opens exactly as before the sync, never claiming to be a browser. */
    @Test
    fun iptvSourcesOpenWithoutTheBrowserAgent() {
        val panels: (String) -> Boolean = { it == "panel.example.net" }

        assertEquals(emptyMap(), ua.openingHeaders("http://panel.example.net/live/u/p/1.ts", emptyMap(), iptvSource = false, isPanelHost = panels))
        assertEquals(emptyMap(), ua.openingHeaders("http://other.example.net/1.ts", emptyMap(), iptvSource = true, isPanelHost = panels))
        assertEquals(
            DesktopPlaybackUserAgent.DEFAULT_USER_AGENT,
            ua.openingHeaders("https://cdn.example.com/v.mkv", emptyMap(), iptvSource = false, isPanelHost = panels)["User-Agent"],
        )
        assertEquals(
            "VLC/3.0.20",
            ua.openingHeaders("http://panel.example.net/1.ts", mapOf("User-Agent" to "VLC/3.0.20"), iptvSource = true, isPanelHost = panels)["User-Agent"],
        )
    }
}
