package com.nuvio.app.features.player

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopExternalPlayerExitTest {
    /** A monitor that gives up at once, as MpvPlaybackMonitor does after 15 s with no IPC socket. */
    private class GivesUpMonitor : PlaybackMonitor {
        override fun configure(builder: ProcessBuilder) = Unit
        override suspend fun observe(process: Process, onSample: (ExternalPlaybackSample) -> Unit) = Unit
        override fun close() = Unit
    }

    @Test
    fun theResultWaitsForThePlayerToExitNotForTheMonitorToStop() = runBlocking {
        if (File.separatorChar != '/') return@runBlocking   // needs /bin/sh as the stand-in player
        ProgressFixture("tt9010130").use { fixture ->
            val intent = DesktopPlayerIntent(
                command = listOf("/bin/sh", "-c", "sleep 1"),
                protocol = "mpv",
                request = ExternalPlayerPlaybackRequest(
                    sourceUrl = "https://example.invalid/v.mkv",
                    title = "External playback",
                    playbackSession = fixture.session,
                ),
            )
            val playerAliveAtResult = CompletableDeferred<Boolean>()
            var process: Process? = null
            process = launchExternalPlayer(intent, monitorFor = { GivesUpMonitor() }) {
                // MainAppContent releases the Usenet session here: the player must be gone by now.
                playerAliveAtResult.complete(process?.isAlive ?: true)
            }
            assertNotNull(process)
            val alive = withTimeout(5_000) { playerAliveAtResult.await() }
            assertFalse(alive, "onResult fired while the external player was still playing")
        }
    }
}
