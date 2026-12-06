package com.nuvio.app.features.assistant.internal

import com.nuvio.app.features.assistant.api.AssistantPrefsPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The assistant's choices on THIS computer (PATTERN §4.6, §7), one small JSON file in the app's private data dir:
 * `{"data_notice": 1, "watch_sharing": true}` — the data-use notice shown with this ChatGPT connection, and the
 * Assistant settings switch. Never synced. A file that cannot be read counts as "notice not shown" (the one-time
 * banner shows again) and the switch as on, its default. Keys from earlier builds are ignored.
 */
internal class DesktopAssistantPrefs(private val file: Path) : AssistantPrefsPort {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun dataNoticeVersion(): Int? = (read()[NOTICE] as? JsonPrimitive)?.intOrNull

    override suspend fun recordDataNotice(version: Int) = write { it + (NOTICE to JsonPrimitive(version)) }

    override suspend fun clearDataNotice() = write { it - NOTICE }

    override suspend fun watchSharingOn(): Boolean = (read()[SHARING] as? JsonPrimitive)?.booleanOrNull ?: true

    override suspend fun setWatchSharingOn(on: Boolean) = write { it + (SHARING to JsonPrimitive(on)) }

    private suspend fun write(change: (Map<String, kotlinx.serialization.json.JsonElement>) -> Map<String, kotlinx.serialization.json.JsonElement>) =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val next = JsonObject(change(readUnlocked().filterKeys { it == NOTICE || it == SHARING }))
                Files.createDirectories(file.parent)
                val tmp = file.resolveSibling("${file.fileName}.tmp")
                Files.writeString(tmp, next.toString())
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                Unit
            }
        }

    private suspend fun read(): JsonObject = lock.withLock { withContext(Dispatchers.IO) { readUnlocked() } }

    private fun readUnlocked(): JsonObject = runCatching {
        if (!Files.exists(file)) return JsonObject(emptyMap())
        json.parseToJsonElement(Files.readString(file)) as JsonObject
    }.getOrDefault(JsonObject(emptyMap()))

    private companion object {
        const val NOTICE = "data_notice"
        const val SHARING = "watch_sharing"
    }
}
