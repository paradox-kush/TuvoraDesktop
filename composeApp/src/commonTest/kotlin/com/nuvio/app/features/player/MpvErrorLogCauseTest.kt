package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** mpv client.h log levels (the desktop [MpvErrorLog] takes the raw numbers). */
private const val ERROR = 20
private const val WARN = 30

class MpvErrorLogCauseTest {

    @Test
    fun `B344 ffmpegs fixed open failure reasons are kept without the host`() {
        // Windows 1.23.4 (support code CPMBS42E): a Stalker live open failed with only "loading failed", so the
        // error screen and the report said nothing. FFmpeg had logged why; only its fixed phrase may be kept.
        val log = MpvErrorLog()
        log.onLog("ffmpeg", ERROR, "tcp: Connection to tcp://203.0.113.9:8080 failed: Operation timed out")
        assertEquals("[ffmpeg] Operation timed out", log.logLine())
        val ended = MpvErrorLog()
        ended.onLog("ffmpeg", WARN, "http: Stream ends prematurely at 0, should be 18446744073709551615")
        ended.onLog("ffmpeg", ERROR, "portal.example.com:8080/play/1.ts: End of file")
        assertEquals("[ffmpeg] Stream ends prematurely\n[ffmpeg] End of file", ended.logLine())
        assertFalse(ended.logLine().orEmpty().contains("example.com"), "no host in the kept line")
        val reset = MpvErrorLog()
        reset.onLog("curl", ERROR, "error: Input/output error")
        reset.onLog("ffmpeg", ERROR, "tcp: Connection to tcp://203.0.113.9:80 failed: Connection reset by peer")
        assertEquals("[curl] Input/output error\n[ffmpeg] Connection reset by peer", reset.logLine())
        // Diagnostics only: an empty answer is not a connect failure, so live recovery is unchanged.
        assertFalse(mpvLiveEndFileNamesNetworkCause(true, false, "error", ended.logLine()))
    }

    @Test
    fun `a keepalive line that names a segment is still dropped`() {
        val log = MpvErrorLog()
        log.onLog("ffmpeg", WARN, "hls: keepalive request failed for 'seg1.ts' with error: Connection reset")
        assertEquals(null, log.logLine())
    }
}
