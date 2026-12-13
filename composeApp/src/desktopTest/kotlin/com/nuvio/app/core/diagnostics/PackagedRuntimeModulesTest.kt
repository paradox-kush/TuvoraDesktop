package com.nuvio.app.core.diagnostics

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The memory-pressure snapshot reads its class histogram from the DiagnosticCommand MBean (`gcClassHistogram`).
 * Verified on Temurin 17.0.19 and 21.0.12 jlinked runtimes: with `jdk.management` but WITHOUT `jdk.jfr`, the MBean
 * exists yet lists only `jfrConfigure`, so `gcClassHistogram` fails with "Method ... not found". The packaged app
 * is jlinked from this module list, so it must keep both.
 */
class PackagedRuntimeModulesTest {
    @Test
    fun packagedRuntimeKeepsTheModulesTheClassHistogramNeeds() {
        val script = File("build.gradle.kts")
        assertTrue(script.isFile, "build.gradle.kts not found from ${File(".").absolutePath}")
        val modulesBlock = Regex("""modules\(([\s\S]*?)\n\s*\)""").find(script.readText())?.groupValues?.get(1).orEmpty()

        listOf("java.management", "jdk.management", "jdk.jfr").forEach { module ->
            assertTrue("\"$module\"" in modulesBlock, "nativeDistributions.modules must include $module")
        }
    }
}
