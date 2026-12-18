package com.nuvio.app.features.player

/**
 * Remembers the result of the external-player scan (PATH, app folders, the Windows registry, Linux
 * .desktop files) so composition never repeats it. Composables ask for the available players on every
 * recomposition (`resolveAvailableExternalPlayerId`), and the first scan is preloaded off Main at app
 * start, so after that a read is a field access. [get] with `refresh` (the settings list's Refresh) and
 * [invalidate] (a custom player chosen) are the only ways to scan again. Concurrent first readers share
 * one scan instead of each running their own.
 */
internal class PlayerDiscoveryCache<T : Any>(private val scan: () -> T) {
    private val lock = Any()

    @Volatile
    private var value: T? = null

    fun get(refresh: Boolean = false): T {
        if (!refresh) value?.let { return it }
        synchronized(lock) {
            if (!refresh) value?.let { return it }
            return scan().also { value = it }
        }
    }

    fun invalidate() {
        value = null
    }
}
