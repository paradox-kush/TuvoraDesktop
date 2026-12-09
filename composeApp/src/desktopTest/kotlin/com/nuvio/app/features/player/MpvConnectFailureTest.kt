package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Twin of NuvioMobile MpvErrorLogTest.liveOpenRefusedByTheHostIsReportedAsANetworkCause (sim pass 12-09 F-2).
class MpvConnectFailureTest {
    private val error = 20
    private val warn = 30

    @Test
    fun aRefusedConnectKeepsOnlyItsCauseAndNamesANetworkCause() {
        // libmpv ends a refused open with END_FILE "loading failed" only; FFmpeg's tcp line is the one carrier.
        val log = MpvErrorLog()
        log.onLog("ffmpeg", error, "tcp: Connection to tcp://127.0.0.1:9 failed: Connection refused")
        assertEquals("[ffmpeg] Connection refused", log.logLine())
        assertFalse(log.logLine().orEmpty().contains("127.0.0.1"), "no host in the kept line")
        assertTrue(mpvLiveEndFileNamesNetworkCause(true, false, "error", log.logLine()))
        assertFalse(mpvLiveEndFileNamesNetworkCause(true, true, "error", log.logLine()), "a played stream keeps the freeze ladder")
        assertFalse(mpvLiveEndFileNamesNetworkCause(true, false, "eof", log.logLine()), "a clean end is the freeze ladder's")
        assertFalse(mpvLiveEndFileNamesNetworkCause(true, false, "error", "[ffmpeg] http: HTTP error 458 "), "a status is a status")
    }

    @Test
    fun otherFfmpegLinesStillCarryNoHost() {
        val log = MpvErrorLog()
        log.onLog("ffmpeg", warn, "hls: keepalive request failed for 'seg1.ts' with error: Connection reset")
        log.onLog("ffmpeg", warn, "tcp: Failed to resolve hostname bad.example: Name or service not known")
        assertEquals("[ffmpeg] Failed to resolve hostname", log.logLine())
    }
}
