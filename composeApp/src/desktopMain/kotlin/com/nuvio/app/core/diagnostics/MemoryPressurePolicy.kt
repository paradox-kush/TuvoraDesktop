package com.nuvio.app.core.diagnostics

/**
 * Which heap pool the memory-pressure snapshot watches and when it fires. Pure: no JMX.
 *
 * The threshold is a COLLECTION-usage threshold (usage right after a GC), so ordinary allocation churn that a GC
 * clears never trips it; only a heap that stays full after collecting does.
 */
internal object MemoryPressurePolicy {
    const val THRESHOLD_FRACTION = 0.85

    data class HeapPool(val name: String, val maxBytes: Long, val supportsCollectionThreshold: Boolean)

    /**
     * The old generation: what is left in it after a GC is the live set that can run out. Named old/tenured pools
     * first (G1 "G1 Old Gen", Parallel "PS Old Gen", Serial "Tenured Gen", ZGC "ZGC Old Generation"); otherwise
     * the largest pool with a max (single-pool collectors). Eden and Survivor are not watched: Serial gives Eden a
     * max, but what survives a GC there is not the live set.
     */
    fun choosePool(pools: List<HeapPool>): HeapPool? {
        val eligible = pools.filter { it.supportsCollectionThreshold && it.maxBytes > 0 }
        return eligible.firstOrNull { pool ->
            pool.name.contains("old", ignoreCase = true) || pool.name.contains("tenured", ignoreCase = true)
        } ?: eligible.filterNot { pool ->
            pool.name.contains("eden", ignoreCase = true) || pool.name.contains("survivor", ignoreCase = true)
        }.maxByOrNull { it.maxBytes }
    }

    /** 0 disables a collection-usage threshold, which is what an unbounded pool gets. */
    fun thresholdBytes(maxBytes: Long, fraction: Double = THRESHOLD_FRACTION): Long =
        if (maxBytes <= 0) 0L else (maxBytes * fraction).toLong()
}

/**
 * At most one snapshot per [minIntervalMs] and [maxPerRun] per process. The class histogram forces a full GC (a
 * stop-the-world pause on a nearly full heap), and a heap that stays above the threshold trips it after every GC.
 * Pure: time is passed in.
 */
internal class MemoryPressureThrottle(
    private val minIntervalMs: Long = MIN_INTERVAL_MS,
    private val maxPerRun: Int = MAX_PER_RUN,
) {
    private var lastTakenAtMs: Long? = null

    var taken: Int = 0
        private set

    @Synchronized
    fun tryAcquire(nowMs: Long): Boolean {
        if (taken >= maxPerRun) return false
        val last = lastTakenAtMs
        if (last != null && nowMs - last < minIntervalMs) return false
        lastTakenAtMs = nowMs
        taken += 1
        return true
    }

    companion object {
        const val MIN_INTERVAL_MS = 10 * 60_000L
        const val MAX_PER_RUN = 3
    }
}
