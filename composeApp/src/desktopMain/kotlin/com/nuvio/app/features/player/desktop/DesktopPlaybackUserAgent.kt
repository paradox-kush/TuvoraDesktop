package com.nuvio.app.features.player.desktop

import java.net.URI
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal object DesktopPlaybackUserAgent {
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
    const val FALLBACK_USER_AGENT = "TuvoraPlayer/1.0"
    private val UA_REJECTION_CODES = setOf(428, 403)
    private const val FALLBACK_UA_HOSTS_MAX = 64
    private val CREDENTIAL_HEADERS = listOf(
        "Authorization", "X-Plex-Token", "X-Emby-Token", "X-Emby-Authorization", "X-MediaBrowser-Token",
        "X-Silo-Device-Id",
    )

    private val fallbackUaHosts: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    fun isBrowserUserAgent(userAgent: String?): Boolean =
        userAgent?.trim()?.startsWith("Mozilla/", ignoreCase = true) == true

    fun userAgent(headers: Map<String, String>): String? =
        headers.entries
            .firstOrNull { it.key.trim().equals("User-Agent", ignoreCase = true) && it.value.isNotBlank() }
            ?.value
            ?.trim()

    fun withDefaultUserAgent(headers: Map<String, String>): Map<String, String> {
        if (userAgent(headers) != null) return headers
        return headers + ("User-Agent" to DEFAULT_USER_AGENT)
    }

    fun withFallbackUserAgent(headers: Map<String, String>): Map<String, String> {
        val updated = LinkedHashMap<String, String>(headers.size + 1)
        headers.forEach { (key, value) ->
            if (!key.trim().equals("User-Agent", ignoreCase = true)) updated[key] = value
        }
        updated["User-Agent"] = FALLBACK_USER_AGENT
        return updated
    }

    /**
     * The headers a source opens with. Upstream gives every source with no User-Agent a browser one; fork rule (sync 18,
     * owner decision): an IPTV source (a panel or stream host, a single-use link, a permissive-TLS panel source) opens
     * exactly as before, with libmpv's own agent. A WAF flags a client that claims to be a browser but isn't (HTTP 456).
     */
    fun openingHeaders(
        url: String,
        headers: Map<String, String>,
        iptvSource: Boolean,
        isPanelHost: (String) -> Boolean,
    ): Map<String, String> {
        if (iptvSource || hostOf(url)?.let(isPanelHost) == true) return headers
        return withDefaultUserAgent(headers)
    }

    fun usesFallbackForHost(url: String, headers: Map<String, String>): Boolean =
        isFallbackUserAgentHost(url) && isBrowserUserAgent(userAgent(headers))

    /**
     * The headers for one re-open with the other User-Agent, or null for no retry. Fork guard (same rule as TV's
     * UserAgentFallbackPolicy): the re-open is a second request for the same URL, so it never runs for
     *  - a single-use link (Stalker `create_link`, see LiveLinkReconnectPolicy): the first open spent the token;
     *  - an IPTV panel or stream host ([isPanelHost]): a 403 there means expired or over the line's connection limit,
     *    and a repeat only spends the provider's connection budget;
     *  - a signed-in media server (the request carries a credential header): a 403 means "not signed in".
     * Only a plain add-on / CDN stream may retry.
     */
    fun retryHeaders(
        httpStatus: Int?,
        sentHeaders: Map<String, String>,
        requestedHeaders: Map<String, String>,
        fallbackFromHostCache: Boolean,
        alreadyRetried: Boolean,
        singleUseLink: Boolean = false,
        url: String? = null,
        isPanelHost: (String) -> Boolean = { false },
    ): Map<String, String>? {
        if (singleUseLink) return null
        if (url != null && hostOf(url)?.let(isPanelHost) == true) return null
        if (requestedHeaders.keys.any { key -> CREDENTIAL_HEADERS.any { it.equals(key.trim(), ignoreCase = true) } }) return null
        if (alreadyRetried || httpStatus !in UA_REJECTION_CODES) return null
        if (fallbackFromHostCache) return requestedHeaders
        if (!isBrowserUserAgent(userAgent(sentHeaders))) return null
        return withFallbackUserAgent(requestedHeaders)
    }

    fun isFallbackUserAgentHost(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return host in fallbackUaHosts
    }

    fun rememberFallbackUserAgentHost(url: String) {
        val host = hostOf(url) ?: return
        if (isLoopbackHost(host)) return
        if (fallbackUaHosts.size >= FALLBACK_UA_HOSTS_MAX) fallbackUaHosts.clear()
        fallbackUaHosts.add(host)
    }

    fun forgetFallbackUserAgentHost(url: String) {
        val host = hostOf(url) ?: return
        fallbackUaHosts.remove(host)
    }

    fun clearFallbackUserAgentHostsForTest() {
        fallbackUaHosts.clear()
    }

    private fun hostOf(url: String): String? =
        runCatching { URI(url.trim()).host }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }

    private fun isLoopbackHost(host: String): Boolean =
        host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
}
