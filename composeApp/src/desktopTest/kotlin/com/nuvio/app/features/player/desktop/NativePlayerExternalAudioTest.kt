package com.nuvio.app.features.player.desktop

import java.util.Collections
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression (2026-12-06, "trailers play with no sound"): the trailer popup passes a YouTube trailer's separate audio as
 * `sourceAudioUrl`. Since sync 21 it opens with the video as one EDL source (upstream 39ef2d9ef, [mpvPlaybackSource])
 * instead of the fork's per-create loadfile options; the audio must still survive retry and "start from beginning",
 * and a source without separate audio must open exactly as given.
 */
class NativePlayerExternalAudioTest {
    private val videoUrl = "https://example.invalid/video.mp4"
    private val audioUrl =
        "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1&mn=sn-abc,sn-def&sparams=expire,itag&itag=140"

    private fun recordingController(events: MutableList<String>, created: Semaphore) = NativePlayerController(
        host = NativePlayerHost(),
        nativeCreate = { _, source, _, _, _, _, _, _, _, _, _, _ ->
            events += source
            created.release()
            41L
        },
        nativeDispose = {},
        isHostDisplayable = { true },
        resolveHostView = { NativePlayerHostTarget(viewPtr = 1L) },
        controlsPageUrl = { "about:blank" },
    )

    @Test
    fun aSplitSourcesAudioOpensWithTheVideoAndSurvivesRetryAndRestart() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = Semaphore(0)
        val controller = recordingController(events, created)
        controller.attach(
            sourceUrl = videoUrl,
            sourceHeaders = emptyMap(),
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = 0,
            nvidiaRtxSuperResolutionEnabled = false,
            sourceAudioUrl = audioUrl,
            onError = {},
        )
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.retry()
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.restartFromBeginning()
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.dispose()
        SwingUtilities.invokeAndWait {}

        val expected = mpvPlaybackSource(videoUrl, audioUrl)
        assertTrue(expected.startsWith("edl://"))
        assertEquals(listOf(expected, expected, expected), events.toList())
    }

    @Test
    fun aSourceWithoutSeparateAudioOpensAsGiven() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = Semaphore(0)
        val controller = recordingController(events, created)
        controller.attach(
            sourceUrl = "https://example.invalid/movie.mkv",
            sourceHeaders = emptyMap(),
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = 0,
            nvidiaRtxSuperResolutionEnabled = false,
            onError = {},
        )
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.dispose()
        SwingUtilities.invokeAndWait {}

        assertEquals(listOf("https://example.invalid/movie.mkv"), events.toList())
    }
}
