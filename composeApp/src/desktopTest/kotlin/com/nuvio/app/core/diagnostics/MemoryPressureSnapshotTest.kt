package com.nuvio.app.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemoryPressureSnapshotTest {
    private val mib = 1024L * 1024L

    private fun snapshot(histogram: ClassHistogram?, status: String = "ok") = MemoryPressureSnapshot(
        sequence = 1,
        poolName = "G1 Old Gen",
        poolUsedAfterGcBytes = 891 * mib,
        poolMaxBytes = 1024 * mib,
        heapUsedBytes = 950 * mib,
        heapMaxBytes = 1024 * mib,
        uptimeMs = 3_725_000,
        histogram = histogram,
        histogramStatus = status,
    )

    private val histogram = ClassHistogram(
        rows = listOf(
            HistogramRow("byte[]", 16973, 410 * mib),
            HistogramRow("java.lang.String", 16795, 80 * mib),
            HistogramRow("int[]", 120, 30 * mib),
            HistogramRow("java.lang.Object[]", 50, 2 * mib),
        ),
        totalInstances = 40000,
        totalBytes = 600 * mib,
    )

    @Test
    fun breadcrumbNamesThePercentAfterGcAndTheTopClasses() {
        assertEquals(
            "heap 87% after GC, top: byte[] 410 MB, java.lang.String 80 MB, int[] 30 MB",
            snapshot(histogram).breadcrumbMessage(),
        )
    }

    @Test
    fun breadcrumbSaysWhenThereIsNoHistogram() {
        assertEquals(
            "heap 87% after GC, no class histogram (unavailable)",
            snapshot(null, status = "unavailable").breadcrumbMessage(),
        )
    }

    @Test
    fun contextCarriesHeapPoolUptimeAndTopRows() {
        val context = snapshot(histogram).toContext()

        assertEquals("G1 Old Gen", context["pool"])
        assertEquals(87, context["pool_after_gc_pct"])
        assertEquals(891L, context["pool_used_after_gc_mb"])
        assertEquals(1024L, context["pool_max_mb"])
        assertEquals(950L, context["heap_used_mb"])
        assertEquals(1024L, context["heap_max_mb"])
        assertEquals(3725L, context["uptime_s"])
        assertEquals("ok", context["histogram"])
        assertEquals(600L, context["histogram_total_mb"])
        @Suppress("UNCHECKED_CAST")
        val top = context["top"] as List<Map<String, Any>>
        assertEquals(4, top.size)
        assertEquals(mapOf("class" to "byte[]", "instances" to 16973L, "bytes" to 410 * mib, "mb" to 410L), top[0])
    }

    @Test
    fun contextWithoutHistogramStillHasTheHeapNumbers() {
        val context = snapshot(null, status = "failed:ReflectionException").toContext()

        assertEquals("failed:ReflectionException", context["histogram"])
        assertEquals(87, context["pool_after_gc_pct"])
        assertFalse(context.containsKey("top"))
    }

    @Test
    fun contextHoldsOnlyNumbersAndClassNames() {
        // No paths, URLs or user data: the only strings are the pool name, the status and class names.
        val strings = snapshot(histogram).toContext().values.flatMap { value ->
            when (value) {
                is String -> listOf(value)
                is List<*> -> value.flatMap { (it as Map<*, *>).values.filterIsInstance<String>() }
                else -> emptyList()
            }
        }
        assertTrue(strings.none { it.contains('/') || it.contains('\\') || it.contains("://") }, strings.toString())
    }
}
