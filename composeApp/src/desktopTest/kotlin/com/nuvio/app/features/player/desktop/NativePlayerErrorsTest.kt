package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.AUDIO_DRM_ERROR_PREFIX
import com.nuvio.app.features.player.MpvErrorLog
import com.nuvio.app.features.player.mpvHttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativePlayerErrorsTest {
    @Test
    fun namesLoadingFailedForErrorThirteen() {
        assertEquals("loading failed", mpvErrorText(-13))
        assertEquals("mpv error -99", mpvErrorText(-99))
    }

    @Test
    fun diagnosticLogKeepsWarningsAndErrorsWithoutUrls() {
        assertEquals(
            "mpv_log level=20 prefix=ffmpeg message=https: HTTP error 502 Bad Gateway <url>",
            mpvDiagnosticLogLine("ffmpeg", 20, "https: HTTP error 502 Bad Gateway https://cdn.example.com/v.mkv?psig=secret\n"),
        )
        assertNull(mpvDiagnosticLogLine("cplayer", 40, "VO: [gpu-next] 3840x2160 yuv420p10\n"))
        assertNull(mpvDiagnosticLogLine("stream", 30, "\n"))
    }

    /** FFmpeg's network modules warn with bare hosts and tcp:// tokens: none may reach the desktop log. */
    @Test
    fun diagnosticLogNeverNamesAProviderHost() {
        assertNull(mpvDiagnosticLogLine("ffmpeg", 30, "tcp: Connection to tcp://panel.example.net:8080 failed: Connection refused\n"))
        assertNull(mpvDiagnosticLogLine("ffmpeg/http", 30, "Opening panel.example.net:8080 failed\n"))
        val line = mpvDiagnosticLogLine("stream", 20, "Failed to open 203.0.113.9:8080 via panel.example.net (rtmp://x.example/y)\n").orEmpty()
        assertTrue(line.isNotEmpty())
        listOf("203.0.113.9", "panel.example.net", "x.example").forEach { assertTrue(!line.contains(it), line) }
        assertEquals(
            "mpv_log level=30 prefix=cplayer message=mpv 0.39.0 failed",
            mpvDiagnosticLogLine("cplayer", 30, "mpv 0.39.0 failed\n"),
        )
    }

    /**
     * Upstream 8246e4d6d sends "mpvEndFileAudioError" when the audio track failed to initialise but never read it on
     * the Kotlin side: the error vanished and "Play anyway without audio" never showed (sync 19).
     */
    @Test
    fun anAudioEndFileErrorIsAnAudioDrmFailure() {
        val audio = mpvEndFileEventError("mpvEndFileAudioError", -14, null, offerPlayWithoutAudio = true)
        assertTrue(audio != null && audio.startsWith(AUDIO_DRM_ERROR_PREFIX), audio)
        val plain = mpvEndFileEventError("mpvEndFileError", -13, null)
        assertTrue(plain != null && !plain.startsWith(AUDIO_DRM_ERROR_PREFIX), plain)
        assertNull(mpvEndFileEventError("paused", 1.0.toInt(), null))
    }

    /**
     * The bridges flag an end after any error-level `ad`/`ao` log line. Unless AudioOnlyFallbackPolicy allows the
     * offer (a ClearKey source, not single-use, not IPTV), that end must read as an ordinary playback error: no
     * "audio unavailable" hint and no "Play without audio" that would re-open the link.
     */
    @Test
    fun anAudioEndFileErrorWithoutTheOfferIsAnOrdinaryError() {
        val audio = mpvEndFileEventError("mpvEndFileAudioError", -13, null, offerPlayWithoutAudio = false)
        assertTrue(audio != null && !audio.startsWith(AUDIO_DRM_ERROR_PREFIX), audio)
        assertEquals(mpvEndFileEventError("mpvEndFileError", -13, null), audio)
    }

    @Test
    fun endFileErrorShowsHttpStatusFromMpvLog() {
        val log = MpvErrorLog()
        log.onLog("ffmpeg", 20, "https: HTTP error 403 Forbidden\n")
        log.onLog("stream", 20, "Failed to open https://cdn.example.com/video.m3u8.\n")

        val message = mpvEndFileErrorMessage(-13, log.logLine())

        assertEquals(403, mpvHttpStatusCode(log.logLine()))
        assertTrue(message.contains("HTTP 403 Forbidden"), message)
        assertTrue(!message.contains("cdn.example.com"), message)
    }

    @Test
    fun endFileErrorIgnoresDeprecationWarningAndYtdlHttpLine() {
        val log = MpvErrorLog()
        log.onLog("cplayer", 30, "Warning: option --vd-lavc-software-fallback was replaced with --hwdec-software-fallback and might be removed in the future.\n")
        log.onLog("ffmpeg", 30, "https: HTTP error 502 Bad Gateway\n")
        log.onLog("stream", 20, "Failed to open https://pengu.example/direct/abc.\n")
        log.onLog("ytdl_hook", 20, "ERROR: [generic] Unable to download webpage: HTTP Error 502: Bad Gateway (caused by <HTTPError 502: Bad Gateway>)\n")
        log.onLog("ytdl_hook", 20, "youtube-dl failed: unexpected error occurred\n")

        val message = mpvEndFileErrorMessage(-13, log.logLine())

        assertTrue(message.contains("HTTP 502 Bad Gateway [loading failed]"), message)
        assertTrue(!message.contains("software-fallback"), message)
        assertTrue(!message.contains("ytdl", ignoreCase = true), message)
    }
}
