package com.nuvio.app.core.diagnostics

/** One class in a heap histogram: the readable class name, live instances and their shallow bytes. */
internal data class HistogramRow(val className: String, val instances: Long, val bytes: Long)

internal data class ClassHistogram(
    val rows: List<HistogramRow>,
    val totalInstances: Long?,
    val totalBytes: Long?,
)

/**
 * Parses HotSpot `GC.class_histogram` text (the DiagnosticCommand MBean's `gcClassHistogram`), e.g. on JDK 17/21:
 *
 * ```
 *  num     #instances         #bytes  class name (module)
 * -------------------------------------------------------
 *    1:         16973        1182072  [B (java.base@17.0.19)
 *    2:          6965         222880  com.example.Foo
 * Total         85997        4101064
 * ```
 *
 * Pure. Keeps class names only: the module suffix and a hidden class's `/0x…` address are dropped, JVM array
 * descriptors become `byte[]` / `java.lang.String[]`.
 */
internal object ClassHistogramParser {
    const val DEFAULT_LIMIT = 15

    private val rowPattern = Regex("""^\s*\d+:\s+(\d+)\s+(\d+)\s+(\S+)(?:\s+\(.*\))?\s*$""")
    private val totalPattern = Regex("""^\s*Total\s+(\d+)\s+(\d+)\s*$""")
    private const val MAX_CLASS_NAME_LENGTH = 200

    fun parse(text: String, limit: Int = DEFAULT_LIMIT): ClassHistogram {
        val rows = mutableListOf<HistogramRow>()
        var totalInstances: Long? = null
        var totalBytes: Long? = null
        text.lineSequence().forEach { line ->
            val row = rowPattern.matchEntire(line)
            if (row != null) {
                val instances = row.groupValues[1].toLongOrNull()
                val bytes = row.groupValues[2].toLongOrNull()
                if (instances != null && bytes != null) {
                    rows += HistogramRow(readableClassName(row.groupValues[3]), instances, bytes)
                }
                return@forEach
            }
            totalPattern.matchEntire(line)?.let { total ->
                totalInstances = total.groupValues[1].toLongOrNull()
                totalBytes = total.groupValues[2].toLongOrNull()
            }
        }
        return ClassHistogram(
            rows = rows.sortedByDescending { it.bytes }.take(limit.coerceAtLeast(0)),
            totalInstances = totalInstances,
            totalBytes = totalBytes,
        )
    }

    fun readableClassName(raw: String): String {
        val name = raw.substringBefore("/0x")
        val dimensions = name.takeWhile { it == '[' }.length
        if (dimensions == 0) return name.take(MAX_CLASS_NAME_LENGTH)
        val element = name.substring(dimensions)
        val base = when (element) {
            "Z" -> "boolean"
            "B" -> "byte"
            "C" -> "char"
            "S" -> "short"
            "I" -> "int"
            "J" -> "long"
            "F" -> "float"
            "D" -> "double"
            else -> element.removePrefix("L").removeSuffix(";")
        }
        return (base.take(MAX_CLASS_NAME_LENGTH) + "[]".repeat(dimensions))
    }
}
