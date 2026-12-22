package com.nuvio.app.features.player.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Regression (2026-12-22): a live channel that ran dry on libmpv said "Connecting" forever. `estimated-vf-fps` keeps
 * its last value while mpv waits for data, so counting frames from the rate alone never let the stall deadline fire.
 * The native bridges mirror `MpvVideoOutputSignal`: an idle core never counts a frame.
 */
class MpvDryStreamTicksTest {

    @Test
    fun `the native frame counters stop on an idle core`() {
        for (os in listOf("macos/player_bridge.mm", "windows/player_bridge.cpp")) {
            val condition = sourceFile("composeApp/src/desktopMain/native/$os").readText().lines()
                .single { "\"estimated-vf-fps\"" in it && "if (" in it }
            assertTrue("\"core-idle\"" in condition, "$os must not count frames while the core is idle: $condition")
        }
    }

    private fun sourceFile(relativePath: String): Path {
        val relative = Path.of(relativePath)
        return generateSequence(Path.of(System.getProperty("user.dir")).toAbsolutePath()) { it.parent }
            .map { it.resolve(relative) }
            .firstOrNull(Files::isRegularFile)
            ?: error("Could not locate $relative from ${System.getProperty("user.dir")}")
    }
}
