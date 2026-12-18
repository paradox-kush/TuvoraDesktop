package com.nuvio.app.features.player

import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.DesktopPlaybackUserAgent
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File
import java.net.URI

internal actual object ExternalPlayerPlatform {
    actual fun defaultPlayerId(): String? = null

    // The scan touches PATH, app folders, the Windows registry and Linux .desktop files; composition asks for the
    // players on every recomposition, so it is done once (preloaded off Main by [preload]) and served from memory.
    private val discovered = PlayerDiscoveryCache(::scanPlayers)

    // A cached player that has since been uninstalled (or a custom binary deleted) drops out at once: one stat per
    // known player, never a rescan.
    private fun players(refresh: Boolean = false): List<InstalledPlayer> =
        discovered.get(refresh).filter { it.executable.exists() }

    private fun scanPlayers(): List<InstalledPlayer> {
        val installed = installedPlayers(DesktopHostOs.current, handlers = registeredVideoPlayers())
        val custom = PlayerSettingsStorage.loadCustomPlayerPath()?.let { customPlayer(File(it)) } ?: return installed
        return installed.filterNot { it.executable == custom.executable } + custom
    }

    /** Runs the first scan on the calling (background) thread, so the first composition read finds it done. */
    internal fun preload() {
        players()
    }

    private fun customPlayer(file: File): InstalledPlayer? {
        val name = if (file.extension.lowercase() in setOf("app", "exe")) file.nameWithoutExtension else file.name
        return VideoHandler(file, name).toPlayer(DesktopHostOs.current, custom = true)
    }

    internal fun selectCustomPlayer(file: File): ExternalPlayerApp? {
        val player = customPlayer(file) ?: return null
        players().firstOrNull { it.executable == player.executable }?.let { return it.app }
        PlayerSettingsStorage.saveCustomPlayerPath(file.absolutePath)
        discovered.invalidate()
        return player.app
    }

    actual fun chooseCustomPlayer(title: String): ExternalPlayerApp? {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame
        val dialog = FileDialog(owner, title, FileDialog.LOAD)
        val mac = DesktopHostOs.current == DesktopHostOs.MACOS
        val packages = "apple.awt.use-file-dialog-packages"
        val previous = if (mac) System.setProperty(packages, "true") else null
        try {
            if (mac) dialog.directory = "/Applications"
            if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                dialog.setFilenameFilter { _, name -> name.endsWith(".exe", ignoreCase = true) }
            }
            dialog.isVisible = true
            val file = dialog.files.firstOrNull() ?: return null
            return requireNotNull(selectCustomPlayer(file))
        } finally {
            dialog.dispose()
            if (mac) {
                if (previous == null) System.clearProperty(packages) else System.setProperty(packages, previous)
            }
        }
    }

    actual fun availablePlayers(refresh: Boolean): List<ExternalPlayerApp> =
        players(refresh).map { it.app }

    actual fun open(
        request: ExternalPlayerPlaybackRequest,
        playerId: String?,
    ): ExternalPlayerOpenResult = when (val intent = buildIntent(request, playerId)) {
        ExternalPlayerIntentResult.NotConfigured -> ExternalPlayerOpenResult.NotConfigured
        ExternalPlayerIntentResult.Failed -> ExternalPlayerOpenResult.Failed
        is ExternalPlayerIntentResult.Success -> {
            val process = launchExternalPlayer(intent.intent) { result ->
                result?.let { recordExternalPlaybackProgress(it, null) }
            }
            if (process != null) ExternalPlayerOpenResult.Opened else ExternalPlayerOpenResult.Failed
        }
    }

    actual fun buildIntent(
        request: ExternalPlayerPlaybackRequest,
        playerId: String?,
    ): ExternalPlayerIntentResult {
        val player = players().firstOrNull { playerId == null || it.app.id == playerId }
            ?: return ExternalPlayerIntentResult.NotConfigured
        val command = player.command(request) ?: return ExternalPlayerIntentResult.Failed
        return ExternalPlayerIntentResult.Success(DesktopPlayerIntent(command, player.protocol, request))
    }
}

internal class InstalledPlayer(
    app: ExternalPlayerApp,
    val executable: File,
    private val os: DesktopHostOs,
    private val arguments: List<String> = emptyList(),
    val protocol: String? = app.id,
) {
    val app = app.copy(
        supportedHeaders = when (protocol) {
            "mpv", "iina" -> setOf("user-agent", "referer", "referrer", "origin")
            "vlc" -> setOf("user-agent", "referer", "referrer")
            else -> emptySet()
        },
    )

    fun command(request: ExternalPlayerPlaybackRequest): List<String>? {
        val source = request.sourceUrl.trim()
        val uri = runCatching { URI(source) }.getOrNull() ?: return null
        val media = when (uri.scheme?.lowercase()) {
            "http", "https" -> source.takeIf { uri.host != null }
            "file" -> localPath(source)
            else -> null
        } ?: return null
        if (!app.acceptsHeaders(request.sourceHeaders)) return null
        if (!app.supportsPlaybackOptions) {
            return if (os == DesktopHostOs.MACOS && executable.isDirectory) {
                listOf("/usr/bin/open", "-W", "-a", executable.absolutePath, media)
            } else {
                listOf(executable.absolutePath) + arguments + media
            }
        }
        val headers = sanitizePlaybackHeaders(request.sourceHeaders).mapKeys { it.key.lowercase() }
        val userAgent = DesktopPlaybackUserAgent.userAgent(headers)
        val referrer = headers["referer"] ?: headers["referrer"]
        val isIina = protocol == "iina"
        val isMpv = protocol == "mpv" || isIina
        val start = request.resumePositionMs.takeIf { it > 0 }?.div(1000.0)
        val windows = os == DesktopHostOs.WINDOWS
        val title = ExternalPlayerArgumentPolicy.displayTitle(
            request.buildPlayerTitle(includeEpisodeTitle = true).filterNot(Char::isISOControl),
            windows = windows,
        )
        val subtitles = request.subtitles.orEmpty().mapNotNull { localPath(it.url) }.distinct()
        val command = buildList {
            add(executable.absolutePath)
            if (isMpv) {
                val prefix = if (isIina) "--mpv-" else "--"
                if (isIina) {
                    add("--no-stdin")
                    add("--keep-running")
                    if (start != null) add("--mpv-resume-playback=no")
                } else {
                    add("--no-terminal")
                }
                if (title.isNotBlank()) add("${prefix}force-media-title=$title")
                if (start != null) add("${prefix}start=$start")
                if (userAgent != null) add("${prefix}user-agent=$userAgent")
                if (referrer != null) add("${prefix}referrer=$referrer")
                if (isIina) {
                    headers["origin"]?.let { add("--mpv-http-header-fields=Origin: $it") }
                    if (subtitles.isNotEmpty()) {
                        val paths = subtitles.joinToString(":") { it.replace(":", "\\:") }
                        add("--mpv-sub-files=$paths")
                    }
                } else {
                    headers["origin"]?.let { add("--http-header-fields-append=Origin: $it") }
                    subtitles.forEach { add("--sub-file=$it") }
                }
            } else {
                if (os != DesktopHostOs.MACOS) add("--no-one-instance")
                add("--play-and-exit")
                if (title.isNotBlank()) add("--meta-title=$title")
                if (start != null) add("--start-time=$start")
                if (referrer != null) add("--http-referrer=$referrer")
                subtitles.firstOrNull()?.let { add("--sub-file=$it") }
            }
            if (!isIina) add("--")
            add(media)
            if (!isMpv && userAgent != null) add(":http-user-agent=$userAgent")
        }
        // Windows joins argv into one command line without escaping `"`: an argument that would split it is
        // refused (the stream stays in the built-in player) rather than run. Never logs the value.
        if (windows) {
            ExternalPlayerArgumentPolicy.unsafeWindowsArgument(command)?.let { refusal ->
                co.touchlab.kermit.Logger.withTag("ExternalPlayer").w { "Refused a Windows hand-off: $refusal" }
                return null
            }
        }
        return command
    }

    private fun localPath(url: String): String? =
        runCatching { File(URI(url)) }.getOrNull()?.takeIf(File::isFile)?.absolutePath
}
