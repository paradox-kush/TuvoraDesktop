package com.nuvio.app.features.assistant.internal

import com.nuvio.app.features.assistant.api.ChatHistoryStore
import com.nuvio.app.features.assistant.api.StoredChat
import com.nuvio.app.features.assistant.internal.history.StoredChatCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Recent chats on THIS computer (D41): one JSON file per profile under the app's private data dir. Never synced and
 * never sent anywhere. Writes go to a temp file then move into place, so a crash never leaves half a file.
 */
internal class DesktopChatHistoryStore(private val dir: Path) : ChatHistoryStore {
    private val lock = Mutex()

    private fun file(profileId: String): Path = dir.resolve("${safe(profileId)}.json")

    override suspend fun load(profileId: String): Result<List<StoredChat>> = io {
        val f = file(profileId)
        if (!Files.exists(f)) return@io emptyList()
        StoredChatCodec.decode(Files.readString(f)) ?: error("unreadable chat history")
    }

    override suspend fun replaceAll(profileId: String, chats: List<StoredChat>): Result<Unit> = io {
        if (chats.isEmpty()) {
            Files.deleteIfExists(file(profileId))
            return@io
        }
        Files.createDirectories(dir)
        val target = file(profileId)
        val tmp = dir.resolve("${target.fileName}.tmp")
        Files.writeString(tmp, StoredChatCodec.encode(chats))
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    override suspend fun delete(profileId: String, chatId: String): Result<Unit> {
        val current = load(profileId).getOrElse { return Result.failure(it) }
        return replaceAll(profileId, current.filterNot { it.id == chatId })
    }

    override suspend fun deleteAll(profileId: String): Result<Unit> = io { Files.deleteIfExists(file(profileId)); Unit }

    private suspend fun <T> io(block: () -> T): Result<T> = withContext(Dispatchers.IO) {
        lock.withLock { runCatching(block) }
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
}
