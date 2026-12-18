package com.nuvio.app.core.storage

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Desktop media-server sign-in tokens (upstream's `ServerStorage.desktop` kept them in a plain properties file):
 * the sealed file must never hold a readable token.
 */
class SealedFileStoreTest {
    private val dir: Path = Files.createTempDirectory("tuvora-sealed-test")

    @AfterTest
    fun cleanup() {
        dir.toFile().deleteRecursively()
    }

    private class MemoryProvider(var accepts: Boolean = true) : MasterKeyProvider {
        override val name = "memory"
        var key: ByteArray? = null
        override fun load(): ByteArray? = key
        override fun store(key: ByteArray): Boolean { if (!accepts) return false; this.key = key; return true }
        override fun delete() { key = null }
    }

    private fun store(provider: MasterKeyProvider = MemoryProvider(), ns: String = "ns", file: String = "t.json") =
        SealedFileStore(dir.resolve(file), MasterKeyVault(listOf(provider)), ns)

    @Test
    fun aTokenRoundTripsButNeverTouchesDiskReadable() {
        val s = store()
        s.write("server-1", "SECRET-TOKEN-123")
        assertEquals("SECRET-TOKEN-123", s.read("server-1"))
        val onDisk = Files.readString(dir.resolve("t.json"))
        assertFalse(onDisk.contains("SECRET-TOKEN-123"), "the token must be sealed on disk")
        assertTrue(onDisk.contains("server-1"), "only the item key is visible")
    }

    @Test
    fun aBlobMovedToAnotherKeyOrNamespaceDoesNotOpen() {
        val provider = MemoryProvider()
        val a = store(provider, ns = "servers", file = "a.json")
        a.write("k1", "TOKEN")
        val sealed = Files.readString(dir.resolve("a.json")).replace("\"k1\"", "\"k2\"")
        Files.writeString(dir.resolve("a.json"), sealed)
        assertNull(a.read("k2"), "bound to its key")

        val b = store(provider, ns = "other", file = "a.json")
        assertNull(b.read("k1"), "bound to its namespace")
    }

    @Test
    fun withoutTheMasterKeyTheFileReadsAsEmpty() {
        val provider = MemoryProvider()
        val s = store(provider)
        s.write("k", "TOKEN")
        provider.key = null
        assertNull(store(provider).read("k"))
    }

    @Test
    fun aWriteFailsLoudlyWhenNoProtectedStorageExists() {
        val s = store(MemoryProvider(accepts = false))
        assertFailsWith<java.io.IOException> { s.write("k", "TOKEN") }
        assertFalse(Files.exists(dir.resolve("t.json")))
    }

    @Test
    fun removingTheLastItemDeletesTheFileAndClearAllForgetsTheKey() {
        val provider = MemoryProvider()
        val s = store(provider)
        s.write("k", "TOKEN")
        s.write("k", null)
        assertFalse(Files.exists(dir.resolve("t.json")))
        s.write("k", "TOKEN")
        s.clearAll()
        assertFalse(Files.exists(dir.resolve("t.json")))
        assertNull(provider.key)
    }

    /** Thread-safe, as the OS secret store is: one key slot shared by every "process" in a test. */
    private class SharedProvider : MasterKeyProvider {
        override val name = "shared"
        @Volatile var key: ByteArray? = null
        @Synchronized override fun load(): ByteArray? = key
        @Synchronized override fun store(key: ByteArray): Boolean { this.key = key; return true }
        @Synchronized override fun delete() { key = null }
    }

    private fun runTogether(threads: Int, work: (Int) -> Unit): List<Throwable> {
        val start = java.util.concurrent.CountDownLatch(1)
        val failures = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val pool = (0 until threads).map { t ->
            Thread { start.await(); try { work(t) } catch (e: Throwable) { failures += e } }.also { it.start() }
        }
        start.countDown()
        pool.forEach { it.join(60_000) }
        return failures
    }

    // Sentry DESKTOP-5/7 (B337): every writer shared one fixed "<name>.tmp", so concurrent writers failed with
    // FileAlreadyExistsException (creating it) and NoSuchFileException (moving it after another writer had). Old code
    // throws here; each write now has its own temp file.
    @Test
    fun concurrentWritesOfOneFileNeverCollideOnATempFile() {
        val target = dir.resolve("server-credentials.json")
        val failures = runTogether(8) { t -> repeat(25) { i -> writePrivate(target, "writer-$t-$i") } }
        assertEquals(emptyList<String>(), failures.map { it.javaClass.simpleName + ": " + it.message })
        assertTrue(Files.readString(target).startsWith("writer-"))
        val leftovers = Files.list(dir).use { files -> files.map { it.fileName.toString() }.filter { it.endsWith(".tmp") }.toList() }
        assertEquals(emptyList<String>(), leftovers, "no temp file is left behind")
    }

    // Sentry DESKTOP-5/6/7 (B337): several Tuvora windows write the same sealed file. Each has its own store and vault,
    // so with only an in-process lock they dropped each other's entries and could each mint (and seal under) a
    // different master key - and a failed key write read as "no protected storage". Old code loses entries or throws.
    @Test
    fun twoAppInstancesWritingOneStoreKeepEveryEntryUnderOneKey() {
        val provider = SharedProvider()
        val instances = List(2) { SealedFileStore(dir.resolve("t.json"), MasterKeyVault(listOf(provider)), "ns") }
        val failures = runTogether(8) { t -> repeat(10) { i -> instances[t % 2].write("k-$t-$i", "TOKEN-$t-$i") } }
        assertEquals(emptyList<String>(), failures.map { it.javaClass.simpleName + ": " + it.message })
        val fresh = SealedFileStore(dir.resolve("t.json"), MasterKeyVault(listOf(provider)), "ns")
        for (t in 0 until 8) for (i in 0 until 10) assertEquals("TOKEN-$t-$i", fresh.read("k-$t-$i"), "k-$t-$i survives and opens")
    }
}
