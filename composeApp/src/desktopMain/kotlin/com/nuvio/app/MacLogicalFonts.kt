package com.nuvio.app

import java.awt.Font
import java.awt.image.BufferedImage

/**
 * Keeps the app launchable on a Mac where Java cannot find its own fonts (TUVORA-DESKTOP-A, macOS 27.2).
 *
 * On macOS the JDK builds its logical fonts (Dialog, SansSerif, DialogInput) as copies of Lucida Grande. When its
 * native font listing stops early (one bad installed font is the likely trigger) or that family is disabled, they are
 * never registered, every unknown font name falls back to a null Dialog, and the first text AWT measures throws a
 * NullPointerException. For us that was the menu bar, so the app never opened. FrostWire hit the same crash and
 * rebuilds the fonts the same way (frostwire/frostwire#1484).
 *
 * Compose draws its own text with Skia and needs none of this. So when the repair fails too, the app opens without
 * the menu bar ([usable] is false) instead of crashing.
 */
internal object MacLogicalFonts {
    enum class Outcome {
        /** Java's fonts work: nothing was changed. */
        HEALTHY,

        /** They were missing and have been rebuilt. */
        REPAIRED,

        /** They are missing and could not be rebuilt: no AWT component may draw text. */
        UNUSABLE,
    }

    private val logicalNames = listOf("Dialog", "SansSerif", "DialogInput", "Serif", "Monospaced")

    /** Whether AWT/Swing can measure text. True until [repairIfMissing] finds otherwise. */
    @Volatile
    var usable: Boolean = true
        private set

    /** Never throws. Call on macOS once AWT has started and before any AWT component draws text. */
    fun repairIfMissing(rebuildFonts: () -> Unit = ::rebuild): Outcome {
        if (fontsWork()) return Outcome.HEALTHY.also { usable = true }
        // A later Java may close or change the internals the rebuild needs.
        runCatching { rebuildFonts() }
        val works = fontsWork()
        usable = works
        return if (works) Outcome.REPAIRED else Outcome.UNUSABLE
    }

    internal fun fontsWork(): Boolean = logicalNames.all(::measures)

    private fun measures(name: String): Boolean = runCatching {
        val graphics = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        try {
            graphics.getFontMetrics(Font(name, Font.PLAIN, 12)).stringWidth("Tuvora") > 0
        } finally {
            graphics.dispose()
        }
    }.getOrDefault(false)

    /** A family every Mac has, with the PostScript name of its faces, as the JDK's own listing registers them. */
    private class Source(val family: String, val faces: List<String>)

    private val sans = Source(
        "Helvetica Neue",
        listOf("HelveticaNeue", "HelveticaNeue-Bold", "HelveticaNeue-Italic", "HelveticaNeue-BoldItalic"),
    )
    private val serif = Source("Times", listOf("Times-Roman", "Times-Bold", "Times-Italic", "Times-BoldItalic"))
    private val mono = Source("Menlo", listOf("Menlo-Regular", "Menlo-Bold", "Menlo-Italic", "Menlo-BoldItalic"))

    /**
     * Rebuilds each missing logical font with the JDK's own `setupLogicalFonts`, from a family that is still
     * registered, or from one registered here first. Needs `--add-opens java.desktop/sun.font` (build.gradle.kts).
     */
    private fun rebuild() {
        val familyOf = Class.forName("sun.font.FontFamily").getMethod("getFamily", String::class.java)
        fun registered(family: String) = familyOf.invoke(null, family) != null

        val manager = Class.forName("sun.font.SunFontManager").getMethod("getInstance").invoke(null)
        val text = String::class.java
        val registerFont = manager.javaClass.getDeclaredMethod("registerFont", text, text).apply { isAccessible = true }
        val setupLogicalFonts = manager.javaClass.getDeclaredMethod("setupLogicalFonts", text, text, text).apply { isAccessible = true }

        val sources = mapOf("Dialog" to sans, "SansSerif" to sans, "DialogInput" to sans, "Serif" to serif, "Monospaced" to mono)
        for ((logical, source) in sources) {
            if (registered(logical)) continue
            if (!registered(source.family)) {
                source.faces.forEach { face -> registerFont.invoke(manager, face, source.family) }
            }
            setupLogicalFonts.invoke(manager, logical, source.family, source.family)
        }
    }
}
