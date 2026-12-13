package com.nuvio.app.core.diagnostics

import kotlin.math.roundToLong

/**
 * What filled the heap, captured when the old generation stayed above the threshold after a GC (TUVORA-DESKTOP-2:
 * an OutOfMemoryError's stack names whatever allocation happened to fail, not what holds the memory).
 *
 * Numbers, the GC pool name, a status code and class names only: no paths, URLs, titles or user data.
 */
internal data class MemoryPressureSnapshot(
    val sequence: Int,
    val poolName: String,
    val poolUsedAfterGcBytes: Long,
    val poolMaxBytes: Long,
    val heapUsedBytes: Long,
    val heapMaxBytes: Long,
    val uptimeMs: Long,
    /** Null when the histogram could not be taken; [histogramStatus] says why. */
    val histogram: ClassHistogram?,
    /** `ok`, `unavailable` (no DiagnosticCommand MBean or operation) or `failed:<ExceptionClass>`. */
    val histogramStatus: String,
) {
    val percentAfterGc: Int
        get() = if (poolMaxBytes <= 0) 0 else ((poolUsedAfterGcBytes * 100.0) / poolMaxBytes).toInt()

    fun toContext(): Map<String, Any> = buildMap {
        put("snapshot", sequence)
        put("pool", poolName)
        put("pool_after_gc_pct", percentAfterGc)
        put("pool_used_after_gc_mb", mb(poolUsedAfterGcBytes))
        put("pool_max_mb", mb(poolMaxBytes))
        put("heap_used_mb", mb(heapUsedBytes))
        put("heap_max_mb", mb(heapMaxBytes))
        put("uptime_s", uptimeMs / 1000)
        put("histogram", histogramStatus)
        histogram?.totalBytes?.let { put("histogram_total_mb", mb(it)) }
        histogram?.rows?.takeIf { it.isNotEmpty() }?.let { rows ->
            put(
                "top",
                rows.map { row ->
                    mapOf("class" to row.className, "instances" to row.instances, "bytes" to row.bytes, "mb" to mb(row.bytes))
                },
            )
        }
    }

    /** e.g. `heap 87% after GC, top: byte[] 410 MB, java.lang.String 80 MB, int[] 30 MB`. */
    fun breadcrumbMessage(rows: Int = BREADCRUMB_ROWS): String {
        val head = "heap $percentAfterGc% after GC"
        val top = histogram?.rows.orEmpty().take(rows)
        if (top.isEmpty()) return "$head, no class histogram ($histogramStatus)"
        return "$head, top: " + top.joinToString(", ") { "${it.className} ${mb(it.bytes)} MB" }
    }

    companion object {
        const val CONTEXT = "memory_pressure"
        const val BREADCRUMB_CATEGORY = "memory"
        const val STATUS_OK = "ok"
        const val STATUS_UNAVAILABLE = "unavailable"
        private const val BREADCRUMB_ROWS = 3
        private const val MIB = 1024.0 * 1024.0

        fun mb(bytes: Long): Long = if (bytes <= 0) 0L else (bytes / MIB).roundToLong()

        fun failedStatus(error: Throwable): String = "failed:" + (error::class.simpleName ?: "Throwable")
    }
}
