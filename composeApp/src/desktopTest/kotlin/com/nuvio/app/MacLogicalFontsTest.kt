package com.nuvio.app

import java.awt.Font
import java.awt.image.BufferedImage
import java.io.File
import java.lang.reflect.Modifier
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TUVORA-DESKTOP-A: each case breaks Java's font tables in a child JVM (they are process-wide), the way a Mac whose
 * font listing stopped early leaves them. The fonts only exist on macOS, so other systems have nothing to check.
 */
class MacLogicalFontsTest {
    private val onMac = System.getProperty("os.name").startsWith("Mac")

    private fun run(vararg args: String): String {
        val command = buildList {
            add(File(System.getProperty("java.home"), "bin/java").path)
            add("--add-opens=java.desktop/sun.font=ALL-UNNAMED")
            add("-Djava.awt.headless=true")
            add("-cp"); add(System.getProperty("java.class.path"))
            add("com.nuvio.app.MissingFontsFixture")
            addAll(args)
        }
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "the child JVM hung")
        return output.lineSequence().firstOrNull { it.startsWith("RESULT ") } ?: "no result: $output"
    }

    @Test
    fun `the fixture reproduces the reported crash`() {
        if (!onMac) return
        assertEquals("RESULT none NullPointerException", run("all", "none"))
    }

    @Test
    fun `fonts are rebuilt when only Lucida Grande is missing`() {
        if (!onMac) return
        assertEquals("RESULT REPAIRED measured", run("lucida", "repair"))
    }

    @Test
    fun `fonts are rebuilt when the listing stopped before every family`() {
        if (!onMac) return
        assertEquals("RESULT REPAIRED measured", run("all", "repair"))
    }

    @Test
    fun `working fonts are left alone`() {
        if (!onMac) return
        assertEquals("RESULT HEALTHY measured", run("intact", "repair"))
    }

    @Test
    fun `fonts that cannot be rebuilt are reported unusable and never throw`() {
        if (!onMac) return
        assertEquals("RESULT UNUSABLE NullPointerException", run("all", "repair-locked"))
    }
}

/** Child JVM of [MacLogicalFontsTest]: args are what to break (intact, lucida, all) and what to do (none, repair, repair-locked). */
internal object MissingFontsFixture {
    @JvmStatic
    fun main(args: Array<String>) {
        measure("Dialog") // Loads the real fonts first, as the JDK does.
        val managerClass = Class.forName("sun.font.SunFontManager")
        val manager = managerClass.getMethod("getInstance").invoke(null)
        val tables = listOf(managerClass, manager.javaClass, Class.forName("sun.font.FontFamily")).flatMap { type ->
            type.declaredFields.mapNotNull { field ->
                field.isAccessible = true
                runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else manager) }.getOrNull() as? MutableMap<*, *>
            }
        }
        val lucida = setOf("lucida grande", "dialog", "sansserif", "dialoginput")
        when (args[0]) {
            "all" -> tables.forEach { it.clear() }
            "lucida" -> tables.forEach { table ->
                table.keys.removeAll { key -> lucida.any { key.toString().lowercase().startsWith(it) } }
            }
        }
        val outcome = when (args[1]) {
            "repair" -> MacLogicalFonts.repairIfMissing().name
            "repair-locked" -> MacLogicalFonts.repairIfMissing { error("closed by a later Java") }.name
            else -> "none"
        }
        val result = runCatching {
            // "Lucida Grande" and an unknown name both take the Dialog fallback the menu bar takes.
            for (name in listOf("Lucida Grande", "Dialog", "SansSerif", "DialogInput", "Serif", "Monospaced", "No Such Font")) {
                for (style in listOf(Font.PLAIN, Font.BOLD, Font.ITALIC, Font.BOLD or Font.ITALIC)) measure(name, style)
            }
            "measured"
        }.getOrElse { it.javaClass.simpleName }
        println("RESULT $outcome $result")
    }

    private fun measure(name: String, style: Int = Font.PLAIN) {
        val graphics = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        check(graphics.getFontMetrics(Font(name, style, 13)).stringWidth("File") > 0) { "$name measured nothing" }
    }
}
