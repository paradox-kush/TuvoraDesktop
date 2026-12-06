package com.nuvio.app.features.assistant.connection.internal

import com.nuvio.app.core.storage.FileKeyProvider
import com.nuvio.app.core.storage.LinuxSecretToolProvider
import com.nuvio.app.core.storage.MacOsKeychainProvider
import com.nuvio.app.core.storage.MasterKeyProvider
import com.nuvio.app.core.storage.MasterKeyVault
import com.nuvio.app.core.storage.SealedFileStore
import com.nuvio.app.core.storage.WindowsDpapiProvider
import com.nuvio.app.core.storage.writePrivate
import com.nuvio.app.features.assistant.connection.api.ChatGptCredential
import com.nuvio.app.features.assistant.connection.api.ChatGptCredentialStore
import com.nuvio.app.features.assistant.connection.api.SecureStorageUnavailableException
import com.nuvio.app.features.assistant.connection.api.SiwcInstallRecord
import com.nuvio.app.features.assistant.connection.api.SiwcInstallStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * The ChatGPT session in the house secure store: the record is sealed with AES-256-GCM ([SealedFileStore]) in an
 * owner-only file, under a master key that lives ONLY in the OS secret store — macOS Keychain, Windows DPAPI
 * (current user), Linux Secret Service. Unlike the media-server store there is NO key-file fallback: a machine
 * with no reachable secret store cannot keep a ChatGPT session (sign-in reports SecureStorageUnavailable) rather
 * than holding plan tokens behind file permissions alone. The developer switch
 * `-Dtuvora.vault.fileKeyOnly=true` (CI, upgrade proofs) is the only way to get the key file, and it says so.
 */
internal class DesktopChatGptCredentialStore(private val sealed: SealedFileStore) : ChatGptCredentialStore {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun load(): ChatGptCredential? = withContext(Dispatchers.IO) {
        sealed.read(KEY)?.let { runCatching { json.decodeFromString(ChatGptCredential.serializer(), it) }.getOrNull() }
    }

    override suspend fun save(credential: ChatGptCredential) = withContext(Dispatchers.IO) {
        try {
            sealed.write(KEY, json.encodeToString(ChatGptCredential.serializer(), credential))
        } catch (_: IOException) {
            throw SecureStorageUnavailableException("no OS secret store accepted the assistant's master key")
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        // The whole file + its master key: the assistant store holds nothing else.
        sealed.clearAll()
    }

    companion object {
        private const val KEY = "chatgpt-session"
        const val NAMESPACE = "assistant"

        fun forThisMachine(dataDir: Path): DesktopChatGptCredentialStore =
            DesktopChatGptCredentialStore(
                SealedFileStore(
                    file = dataDir.resolve("assistant-chatgpt.sealed"),
                    vault = MasterKeyVault(providersFor(dataDir, System.getProperty("os.name").orEmpty())),
                    aadNamespace = "com.nuvio.assistant",
                ),
            )

        /** OS secret store only; the key file only under the explicit developer switch. */
        fun providersFor(dataDir: Path, osName: String): List<MasterKeyProvider> {
            if (System.getProperty(MasterKeyVault.FILE_KEY_ONLY_PROPERTY) == "true") {
                return listOf(FileKeyProvider(dataDir.resolve("$NAMESPACE-master.key")))
            }
            val os = osName.lowercase(Locale.ROOT)
            val service = "com.nuvio.media.$NAMESPACE"
            return listOf(
                when {
                    os.contains("mac") -> MacOsKeychainProvider(service = service)
                    os.contains("win") -> WindowsDpapiProvider(dataDir.resolve("$NAMESPACE-master-key.dpapi"))
                    else -> LinuxSecretToolProvider(service = service)
                },
            )
        }
    }
}

/** The non-secret install record (host id + issued client id) as a small owner-only JSON file. */
internal class DesktopSiwcInstallStore(private val file: Path) : SiwcInstallStore {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(): SiwcInstallRecord? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(SiwcInstallRecord.serializer(), Files.readString(file)) }.getOrNull()
    }

    override suspend fun write(record: SiwcInstallRecord) = withContext(Dispatchers.IO) {
        writePrivate(file, json.encodeToString(SiwcInstallRecord.serializer(), record))
    }
}
