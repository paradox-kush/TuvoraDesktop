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
 * `sourceAudioUrl`, but the desktop engine never handed it to the native bridge, so `adaptive_separate` trailers played
 * silent. The controller now tells the bridge, right before EVERY create, which extra loadfile options to load with.
 */
class NativePlayerExternalAudioTest {
    private val audioUrl =
        "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1&mn=sn-abc,sn-def&sparams=expire,itag&itag=140"

    @Test
    fun aSplitSourcesAudioRidesTheNextCreatesLoadfileAndSurvivesRetryAndRestart() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = Semaphore(0)
        val controller = NativePlayerController(
            host = NativePlayerHost(),
            nativeCreate = { _, source, _, _, _, _, _, _, _, _, _ ->
                events += "create:$source"
                created.release()
                41L
            },
            nativeDispose = {},
            applyLoadfileOptions = { options -> events += "loadfile:$options" },
            isHostDisplayable = { true },
            resolveHostView = { NativePlayerHostTarget(viewPtr = 1L) },
            controlsPageUrl = { "about:blank" },
        )
        controller.attach(
            sourceUrl = "https://example.invalid/video.mp4",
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

        val expected = "loadfile:audio-files-append=%${audioUrl.length}%$audioUrl"
        assertEquals(listOf(expected, "create:https://example.invalid/video.mp4"), events.take(2))
        assertEquals(listOf(expected, expected, expected), events.filter { it.startsWith("loadfile:") })
    }

    @Test
    fun aSourceWithoutSeparateAudioClearsTheOptionsBeforeItCreates() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = Semaphore(0)
        val controller = NativePlayerController(
            host = NativePlayerHost(),
            nativeCreate = { _, source, _, _, _, _, _, _, _, _, _ ->
                events += "create:$source"
                created.release()
                41L
            },
            nativeDispose = {},
            applyLoadfileOptions = { options -> events += "loadfile:$options" },
            isHostDisplayable = { true },
            resolveHostView = { NativePlayerHostTarget(viewPtr = 1L) },
            controlsPageUrl = { "about:blank" },
        )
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

        assertEquals(listOf("loadfile:", "create:https://example.invalid/movie.mkv"), events.take(2))
    }
}
