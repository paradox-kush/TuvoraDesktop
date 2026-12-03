package com.nuvio.app.features.player

import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_error_source_invalid_content
import nuvio.composeapp.generated.resources.player_error_stream_unavailable
import nuvio.composeapp.generated.resources.player_error_unsupported_format
import org.jetbrains.compose.resources.getString

// httpStatusExplanation / httpStatusExplanationText live in StreamHttpStatusHintPolicy.kt (fork: also words
// 456 provider-firewall and 458/509 connection-limit); upstream's copy here would duplicate them.

/** The reason shown above an mpv error that carries no HTTP status. */
internal suspend fun mpvNonHttpExplanationText(fileError: String?, logLine: String?): String {
    val raw = when (mpvNonHttpExplanationKind(fileError, logLine)) {
        MpvNonHttpExplanationKind.InvalidContent ->
            getString(Res.string.player_error_source_invalid_content, "")
        MpvNonHttpExplanationKind.UnsupportedFormat ->
            getString(Res.string.player_error_unsupported_format, "")
        MpvNonHttpExplanationKind.OpenFailed ->
            getString(Res.string.player_error_stream_unavailable)
    }
    return raw.trim().removeSuffix("[]").trim()
}
