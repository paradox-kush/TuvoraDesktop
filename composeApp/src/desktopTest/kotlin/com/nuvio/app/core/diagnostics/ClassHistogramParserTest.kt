package com.nuvio.app.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** TUVORA-DESKTOP-2: the OOM arrives with no useful stack, so the histogram is what names the cause. */
class ClassHistogramParserTest {
    // Real GC.class_histogram output (Temurin 17.0.19), trimmed, with the header, array, nested-array, hidden-class
    // and unnamed-module rows and the Total line.
    private val sample = """
         num     #instances         #bytes  class name (module)
        -------------------------------------------------------
           1:         16973      429916072  [B (java.base@17.0.19)
           2:          3548         425232  java.lang.Class (java.base@17.0.19)
           3:         16795       84030800  java.lang.String (java.base@17.0.19)
           4:          6965         222880  com.nuvio.app.features.epg.internal.EpgProgramme
           5:          2903         209352  [Ljava.lang.Object; (java.base@17.0.19)
           6:          2464         197528  [J (java.base@17.0.19)
           7:             1             56  [[I (java.base@17.0.19)
           8:             3             48  java.util.regex.Pattern${'$'}${'$'}Lambda${'$'}19/0x800000029 (java.base@17.0.19)
           9:             1             32  [[Lcom.sun.tools.javac.util.JCDiagnostic${'$'}Fragment; (jdk.compiler@17.0.19)
        Total         85997      515211064
    """.trimIndent()

    @Test
    fun parsesRowsLargestFirstWithReadableClassNames() {
        val histogram = ClassHistogramParser.parse(sample, limit = 15)

        assertEquals(9, histogram.rows.size, "every class row, no header and no Total")
        assertEquals(HistogramRow("byte[]", 16973, 429916072), histogram.rows[0])
        assertEquals(HistogramRow("java.lang.String", 16795, 84030800), histogram.rows[1])
        assertEquals("com.nuvio.app.features.epg.internal.EpgProgramme", histogram.rows[3].className, "unnamed module")
        assertEquals(
            listOf(
                "byte[]", "java.lang.String", "java.lang.Class", "com.nuvio.app.features.epg.internal.EpgProgramme",
                "java.lang.Object[]", "long[]", "int[][]", "java.util.regex.Pattern${'$'}${'$'}Lambda${'$'}19",
                "com.sun.tools.javac.util.JCDiagnostic${'$'}Fragment[][]",
            ),
            histogram.rows.map { it.className },
        )
        assertEquals(85997L, histogram.totalInstances)
        assertEquals(515211064L, histogram.totalBytes)
    }

    @Test
    fun keepsOnlyTheTopRowsByBytes() {
        val histogram = ClassHistogramParser.parse(sample, limit = 3)

        assertEquals(listOf("byte[]", "java.lang.String", "java.lang.Class"), histogram.rows.map { it.className })
        assertEquals(515211064L, histogram.totalBytes, "the total still covers the whole heap")
    }

    @Test
    fun defaultLimitIsFifteenRows() {
        val many = buildString {
            appendLine(" num     #instances         #bytes  class name (module)")
            appendLine("-------------------------------------------------------")
            for (i in 1..40) appendLine("  $i:   ${100 - i}   ${(100 - i) * 16}  com.example.C$i")
            appendLine("Total   1000   16000")
        }

        assertEquals(15, ClassHistogramParser.parse(many).rows.size)
    }

    @Test
    fun garbageOrEmptyTextGivesAnEmptyHistogram() {
        val empty = ClassHistogramParser.parse("")
        val garbage = ClassHistogramParser.parse("GC.class_histogram failed: something\nnot a table")

        assertTrue(empty.rows.isEmpty())
        assertEquals(null, empty.totalBytes)
        assertTrue(garbage.rows.isEmpty())
    }

    @Test
    fun readableNamesForEveryPrimitiveArray() {
        val expected = mapOf(
            "[Z" to "boolean[]", "[B" to "byte[]", "[C" to "char[]", "[S" to "short[]",
            "[I" to "int[]", "[J" to "long[]", "[F" to "float[]", "[D" to "double[]",
            "[[[B" to "byte[][][]", "java.lang.String" to "java.lang.String",
        )
        expected.forEach { (raw, readable) ->
            assertEquals(readable, ClassHistogramParser.readableClassName(raw), raw)
        }
    }
}
