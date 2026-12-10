package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.AUDIO_DRM_ERROR_PREFIX
import com.nuvio.app.features.player.httpStatusExplanationText
import com.nuvio.app.features.player.mpvErrorMessage
import com.nuvio.app.features.player.mpvHttpStatusCode
import com.nuvio.app.features.player.mpvNonHttpExplanationText
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_unable_to_play_stream
import org.jetbrains.compose.resources.getString

internal fun mpvErrorText(code: Int): String = when (code) {
    -13 -> "loading failed"
    -14 -> "audio output initialization failed"
    -15 -> "video output initialization failed"
    -16 -> "no audio or video data played"
    -17 -> "unrecognized file format"
    -18 -> "not supported"
    -19 -> "operation not implemented"
    -20 -> "something happened"
    else -> "mpv error $code"
}

internal fun mpvEndFileErrorMessage(errorCode: Int, logLine: String?): String {
    val fileError = mpvErrorText(errorCode)
    return runCatching {
        runBlocking {
            val httpCode = mpvHttpStatusCode(logLine)
            mpvErrorMessage(
                fileError = fileError,
                logLine = logLine,
                codecContext = null,
                fallback = getString(Res.string.player_unable_to_play_stream),
                httpExplanation = httpCode?.let { httpStatusExplanationText(it) }.orEmpty(),
                statusExplanation = if (httpCode == null) mpvNonHttpExplanationText(fileError, logLine) else "",
            )
        }
    }.getOrElse { "Playback failed (mpv error $errorCode)." }
}

/**
 * The playback error a native end-of-file event carries, or null for any other event. An end after an audio
 * decoder/output error ("mpvEndFileAudioError", upstream 8246e4d6d) is marked with [AUDIO_DRM_ERROR_PREFIX] so the
 * player offers "Play anyway without audio" — only when [offerPlayWithoutAudio] (AudioOnlyFallbackPolicy: a ClearKey
 * source that is neither a single-use link nor IPTV); otherwise it is an ordinary playback error.
 */
internal fun mpvEndFileEventError(
    type: String,
    errorCode: Int,
    logLine: String?,
    offerPlayWithoutAudio: Boolean = false,
): String? = when (type) {
    "mpvEndFileError" -> mpvEndFileErrorMessage(errorCode, logLine)
    "mpvEndFileAudioError" ->
        (if (offerPlayWithoutAudio) AUDIO_DRM_ERROR_PREFIX else "") + mpvEndFileErrorMessage(errorCode, logLine)
    else -> null
}

private const val MPV_LOG_LEVEL_WARN = 30
private val MPV_LOG_URL_REGEX = Regex("[a-z][a-z0-9+.-]*://\\S+", RegexOption.IGNORE_CASE)
private val MPV_LOG_HTTP_STATUS_REGEX = Regex("HTTP error \\d{3}", RegexOption.IGNORE_CASE)
// Bare host:port and IPv4 tokens (FFmpeg's tcp/http classes print them without a scheme), so no provider host is logged.
private val MPV_LOG_HOST_PORT_REGEX = Regex("\\b(?:\\d{1,3}(?:\\.\\d{1,3}){3}|[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z][a-z0-9-]*)(?::\\d{2,5})?\\b", RegexOption.IGNORE_CASE)

/**
 * One mpv warn/error line for the desktop log, with nothing that names a provider: URLs of any scheme and bare
 * host:port tokens are replaced, and FFmpeg's network modules (which warn with hosts and ports) are logged only for
 * their "HTTP error NNN" status, the same filter as [com.nuvio.app.features.player.MpvErrorLog].
 */
internal fun mpvDiagnosticLogLine(prefix: String, level: Int, text: String): String? {
    if (level > MPV_LOG_LEVEL_WARN) return null
    val module = prefix.trim()
    val networkModule = com.nuvio.app.features.player.mpvLogPrefixIsHttpModule(prefix, text) ||
        module.equals("ffmpeg", ignoreCase = true) || module.startsWith("ffmpeg/", ignoreCase = true)
    if (networkModule && !MPV_LOG_HTTP_STATUS_REGEX.containsMatchIn(text)) return null
    val message = text.replace(MPV_LOG_URL_REGEX, "<url>")
        .replace(MPV_LOG_HOST_PORT_REGEX, "<host>")
        .replace('\n', ' ').replace('\r', ' ').trim().take(300)
    if (message.isEmpty()) return null
    return "mpv_log level=$level prefix=${prefix.trim()} message=$message"
}
