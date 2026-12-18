package com.nuvio.app.features.player

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerDiscoveryCacheTest {
    @Test
    fun recompositionReadsDoNotRescanTheDisk() {
        val scans = AtomicInteger()
        val cache = PlayerDiscoveryCache { listOf("mpv#${scans.incrementAndGet()}") }
        repeat(50) { assertEquals(listOf("mpv#1"), cache.get(), "a read after the first scan is served from memory") }
        assertEquals(1, scans.get())
        assertEquals(listOf("mpv#2"), cache.get(refresh = true), "the settings Refresh rescans")
        cache.invalidate()
        assertEquals(listOf("mpv#3"), cache.get(), "choosing a custom player rescans once")
        assertEquals(listOf("mpv#3"), cache.get())
        assertEquals(3, scans.get())
    }

    @Test
    fun aPreloadInFlightIsSharedNotRepeated() {
        val scans = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cache = PlayerDiscoveryCache {
            scans.incrementAndGet()
            started.countDown()
            release.await()
            listOf("vlc")
        }
        val preload = thread { cache.get() }
        started.await()
        val reader = thread { cache.get() }
        release.countDown()
        preload.join()
        reader.join()
        assertEquals(1, scans.get(), "the composition read waits for the preload instead of scanning again")
    }
}
