package com.nuvio.app.features.player.desktop

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bundled libmpv defaults to tls-verify=no. The controller tells the native bridge, right before each create, whether
 * THAT source may be verified: yes unless the source is an IPTV panel (PlaybackTlsPolicy.PermissivePanel).
 */
class NativePlayerTlsVerifyTest {
    private fun attachAndCollect(vararg verify: Boolean): List<String> {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = CountDownLatch(verify.size)
        val controller = NativePlayerController(
            host = NativePlayerHost(),
            nativeCreate = { _, source, _, _, _, _, _, _, _, _, _, _ ->
                events += "create:$source"
                created.countDown()
                41L
            },
            nativeDispose = {},
            applyTlsVerify = { v -> events += "tls:$v" },
            isHostDisplayable = { true },
            resolveHostView = { NativePlayerHostTarget(viewPtr = 1L) },
            controlsPageUrl = { "about:blank" },
        )
        verify.forEachIndexed { index, v ->
            controller.attach(
                sourceUrl = "https://example.invalid/$index.mp4",
                sourceHeaders = emptyMap(),
                playWhenReady = true,
                initialPositionMs = 0L,
                decoderPriority = 0,
                nvidiaRtxSuperResolutionEnabled = false,
                tlsVerify = v,
                onError = {},
            )
            assertTrue(created.await(2, TimeUnit.SECONDS) || index < verify.lastIndex)
            controller.dispose()
        }
        SwingUtilities.invokeAndWait {}
        return events.toList()
    }

    @Test
    fun aVerifiedSourceTellsTheBridgeToVerifyBeforeItCreates() {
        assertEquals(listOf("tls:true", "create:https://example.invalid/0.mp4"), attachAndCollect(true).take(2))
    }

    @Test
    fun aPanelSourceTellsTheBridgeNotToVerifyBeforeItCreates() {
        assertEquals(listOf("tls:false", "create:https://example.invalid/0.mp4"), attachAndCollect(false).take(2))
    }

    /** Regression: retry() and "start from beginning" re-created a panel source with tls-verify on (the default). */
    @Test
    fun aRetriedOrRestartedPanelSourceStaysUnverified() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = java.util.concurrent.Semaphore(0)
        val controller = NativePlayerController(
            host = NativePlayerHost(),
            nativeCreate = { _, source, _, _, _, _, _, _, _, _, _, _ ->
                events += "create:$source"
                created.release()
                41L
            },
            nativeDispose = {},
            applyTlsVerify = { v -> events += "tls:$v" },
            isHostDisplayable = { true },
            resolveHostView = { NativePlayerHostTarget(viewPtr = 1L) },
            controlsPageUrl = { "about:blank" },
        )
        controller.attach(
            sourceUrl = "https://panel.invalid/live.ts",
            sourceHeaders = emptyMap(),
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = 0,
            nvidiaRtxSuperResolutionEnabled = false,
            tlsVerify = false,
            onError = {},
        )
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.retry()
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.restartFromBeginning()
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.dispose()
        SwingUtilities.invokeAndWait {}

        assertEquals(listOf("tls:false", "tls:false", "tls:false"), events.filter { it.startsWith("tls:") })
    }

    /**
     * Sync 19: upstream's "Play anyway without audio" re-created the source from its sent header lines with the
     * default TLS. A panel source must re-open unverified and video-only, at the position it stopped.
     */
    @Test
    fun playingAPanelSourceWithoutAudioKeepsItUnverifiedAndDisablesAudio() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = java.util.concurrent.Semaphore(0)
        val controller = NativePlayerController(
            host = NativePlayerHost(),
            nativeCreate = { _, source, _, _, _, positionMs, _, _, _, _, _, _ ->
                events += "create:$source@$positionMs"
                created.release()
                41L
            },
            nativeDispose = {},
            nativeDisableAudio = { handle -> events += "noaudio:$handle" },
            nativePositionMs = { 90_000L },
            applyTlsVerify = { v -> events += "tls:$v" },
            isHostDisplayable = { true },
            resolveHostView = { NativePlayerHostTarget(viewPtr = 1L) },
            controlsPageUrl = { "about:blank" },
        )
        controller.attach(
            sourceUrl = "https://panel.invalid/movie.mkv",
            sourceHeaders = emptyMap(),
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = 0,
            nvidiaRtxSuperResolutionEnabled = false,
            tlsVerify = false,
            onError = {},
        )
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.playWithoutAudio()
        assertTrue(created.tryAcquire(2, TimeUnit.SECONDS))
        controller.dispose()
        SwingUtilities.invokeAndWait {}

        assertEquals(listOf("tls:false", "tls:false"), events.filter { it.startsWith("tls:") })
        assertTrue("create:https://panel.invalid/movie.mkv@90000" in events, events.toString())
        assertEquals(listOf("noaudio:41"), events.filter { it.startsWith("noaudio:") })
    }
}
