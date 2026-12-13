package com.nuvio.app.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryPressurePolicyTest {
    private val mib = 1024L * 1024L

    @Test
    fun choosesTheOldGenerationPoolNotEdenOrSurvivor() {
        // G1 as shipped (-Xmx1g): Eden and Survivor report no max.
        val g1 = listOf(
            MemoryPressurePolicy.HeapPool("G1 Eden Space", maxBytes = -1, supportsCollectionThreshold = true),
            MemoryPressurePolicy.HeapPool("G1 Old Gen", maxBytes = 1024 * mib, supportsCollectionThreshold = true),
            MemoryPressurePolicy.HeapPool("G1 Survivor Space", maxBytes = -1, supportsCollectionThreshold = true),
        )
        // Serial GC: Eden HAS a max, so "largest pool with a max" alone is not enough.
        val serial = listOf(
            MemoryPressurePolicy.HeapPool("Eden Space", maxBytes = 300 * mib, supportsCollectionThreshold = true),
            MemoryPressurePolicy.HeapPool("Tenured Gen", maxBytes = 200 * mib, supportsCollectionThreshold = true),
        )

        assertEquals("G1 Old Gen", MemoryPressurePolicy.choosePool(g1)?.name)
        assertEquals("Tenured Gen", MemoryPressurePolicy.choosePool(serial)?.name)
    }

    @Test
    fun fallsBackToTheLargestBoundedPoolAndSkipsUnsupportedOnes() {
        val pools = listOf(
            MemoryPressurePolicy.HeapPool("Shenandoah", maxBytes = 1024 * mib, supportsCollectionThreshold = true),
            MemoryPressurePolicy.HeapPool("Old Unsupported", maxBytes = 2048 * mib, supportsCollectionThreshold = false),
            MemoryPressurePolicy.HeapPool("Small", maxBytes = 10 * mib, supportsCollectionThreshold = true),
        )

        assertEquals("Shenandoah", MemoryPressurePolicy.choosePool(pools)?.name)
        assertNull(
            MemoryPressurePolicy.choosePool(
                listOf(MemoryPressurePolicy.HeapPool("G1 Eden Space", -1, supportsCollectionThreshold = true)),
            ),
            "no bounded pool means nothing to watch",
        )
    }

    @Test
    fun thresholdIsEightyFivePercentOfThePoolMaxAfterGc() {
        assertEquals((1024 * mib * 0.85).toLong(), MemoryPressurePolicy.thresholdBytes(1024 * mib))
        assertEquals(0L, MemoryPressurePolicy.thresholdBytes(-1), "unbounded pool: no threshold")
    }

    @Test
    fun throttleAllowsOneSnapshotPerTenMinutes() {
        val throttle = MemoryPressureThrottle()
        val tenMinutes = 10 * 60_000L

        assertTrue(throttle.tryAcquire(nowMs = 1_000))
        assertFalse(throttle.tryAcquire(nowMs = 1_000 + 5_000), "a second GC 5 s later must not force another full GC")
        assertFalse(throttle.tryAcquire(nowMs = 1_000 + tenMinutes - 1))
        assertTrue(throttle.tryAcquire(nowMs = 1_000 + tenMinutes))
    }

    @Test
    fun throttleStopsAfterThreeSnapshotsPerRun() {
        val throttle = MemoryPressureThrottle()
        val hour = 60 * 60_000L

        assertTrue(throttle.tryAcquire(0))
        assertTrue(throttle.tryAcquire(hour))
        assertTrue(throttle.tryAcquire(2 * hour))
        assertFalse(throttle.tryAcquire(3 * hour), "at most three per run")
        assertFalse(throttle.tryAcquire(30 * hour))
        assertEquals(3, throttle.taken)
    }

    @Test
    fun aRefusedAttemptDoesNotRestartTheWindow() {
        val throttle = MemoryPressureThrottle(minIntervalMs = 100, maxPerRun = 3)

        assertTrue(throttle.tryAcquire(0))
        assertFalse(throttle.tryAcquire(99))
        assertTrue(throttle.tryAcquire(100), "the window runs from the last snapshot taken, not the last refused one")
    }
}
