package com.nuvio.app.features.assistant.internal

import com.nuvio.app.features.assistant.api.AssistantPrefsPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The assistant's choices on THIS computer (PATTERN §7), one small JSON file in the app's private data dir:
 * `{"watch_history_shared": ["1"]}` — the profiles that said yes to sharing recent titles. Never synced. A file that
 * cannot be read counts as "not shared" (the person is simply asked again), never as a yes.
 */
internal class DesktopAssistantPrefs(private val file: Path) : AssistantPrefsPort {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun watchHistoryShared(profileId: String): Boolean = profileId in read()

    override suspend fun setWatchHistoryShared(profileId: String, shared: Boolean) = lock.withLock {
        withContext(Dispatchers.IO) {
            val now = readUnlocked().toMutableSet()
            if (shared) now += profileId else now -= profileId
            Files.createDirectories(file.parent)
            val tmp = file.resolveSibling("${file.fileName}.tmp")
            val body = JsonObject(mapOf(KEY to JsonArray(now.sorted().map(::JsonPrimitive))))
            Files.writeString(tmp, body.toString())
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            Unit
        }
    }

    private suspend fun read(): Set<String> = lock.withLock { withContext(Dispatchers.IO) { readUnlocked() } }

    private fun readUnlocked(): Set<String> = runCatching {
        if (!Files.exists(file)) return emptySet()
        val root = json.parseToJsonElement(Files.readString(file)) as JsonObject
        (root[KEY] as JsonArray).mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
    }.getOrDefault(emptySet())

    private companion object {
        const val KEY = "watch_history_shared"
    }
}
