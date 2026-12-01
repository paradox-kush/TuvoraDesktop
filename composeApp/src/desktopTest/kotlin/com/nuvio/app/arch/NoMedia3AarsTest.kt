package com.nuvio.app.arch

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Desktop plays through mpv and does not build its Android target, so it ships no media3. The upstream
 * media3 fork AARs it used to carry were never built for or by Tuvora; they only reappeared as binary
 * merge conflicts. Tuvora's media3 AARs come from one place (paradox-kush/media, see the merge
 * playbook's AAR phase) and land in NuvioTV and NuvioMobile only.
 */
class NoMedia3AarsTest {
    private val root: File = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() }

    @Test
    fun `composeApp libs carries no media3 AARs`() {
        val media3Aars = File(root, "composeApp/libs").listFiles().orEmpty()
            .map { it.name }
            .filter { it.endsWith(".aar") && MEDIA3_AAR.matches(it) }
            .sorted()
        assertEquals(emptyList(), media3Aars, "media3 AARs in composeApp/libs (Desktop ships none)")
    }

    private companion object {
        // androidx/media module AAR names (lib-common, lib-exoplayer*, lib-decoder-*, lib-ui, ...);
        // lib-nuvio-engine-android is the torrent engine, not media3.
        val MEDIA3_AAR = Regex(
            "lib-(common|container|database|datasource.*|decoder.*|effect|exoplayer.*|extractor|session|ui.*)-release\\.aar",
        )
    }
}
