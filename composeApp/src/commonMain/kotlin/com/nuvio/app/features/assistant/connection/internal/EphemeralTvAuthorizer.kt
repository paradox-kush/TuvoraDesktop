package com.nuvio.app.features.assistant.connection.internal

import com.nuvio.app.features.assistant.api.TvAuthorization
import com.nuvio.app.features.assistant.api.TvAuthorizer
import com.nuvio.app.features.assistant.connection.api.AuthCrypto
import com.nuvio.app.features.assistant.connection.api.ChatGptCredential
import com.nuvio.app.features.assistant.connection.api.ChatGptCredentialStore
import com.nuvio.app.features.assistant.connection.api.ChatGptHandoverRecord
import com.nuvio.app.features.assistant.connection.api.ConnectionError
import com.nuvio.app.features.assistant.connection.api.HandoverOutcome
import com.nuvio.app.features.assistant.connection.api.HandoverTransport
import com.nuvio.app.features.assistant.connection.api.SignInOutcome
import com.nuvio.app.features.assistant.connection.api.SiwcInstallRecord
import com.nuvio.app.features.assistant.connection.api.SiwcInstallStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Duration

/**
 * The signer's second authorization (PAIRING_CONTRACT §1 step 3): a whole sign-in run on its OWN throw-away stores,
 * so this device's stored ChatGPT credential and install record are never read for tokens, never written, never
 * refreshed. The credential lives in memory for the length of one [authorize] and is gone after it:
 *  - delivered: the shared hand-over deletes it (the TV owns the grant now; it is NOT revoked);
 *  - not delivered or cancelled: the new grant is revoked at OpenAI and the copy deleted.
 *
 * [issuedClientId] is only the non-secret client id OpenAI issued to this install, reused so the person is not
 * asked to register a second client; the host id is fresh (the TV takes its own anyway).
 */
internal class EphemeralTvAuthorizer(
    private val platformWith: (ChatGptCredentialStore, SiwcInstallStore) -> ConnectionPlatform,
    private val crypto: AuthCrypto,
    private val issuedClientId: suspend () -> String?,
    private val signInWait: Duration,
    private val revokeBackoffMillis: List<Long> = listOf(1_000, 3_000),
) : TvAuthorizer {

    override suspend fun authorize(deliver: suspend (ChatGptHandoverRecord) -> Boolean): TvAuthorization {
        val store = EphemeralCredentialStore()
        val install = EphemeralInstallStore(issuedClientId()) { SiwcAuthorize.newHostId(crypto) }
        val connection = DefaultChatGptConnection(platformWith(store, install), signInWait = signInWait, revokeBackoffMillis = revokeBackoffMillis)
        try {
            when (val outcome = connection.signIn()) {
                is SignInOutcome.Failed -> return TvAuthorization.SignInFailed(outcome.error)
                is SignInOutcome.SignedIn -> Unit
            }
            var delivered = false
            val result = connection.handOver(object : HandoverTransport {
                override suspend fun send(record: ChatGptHandoverRecord): Boolean = deliver(record).also { delivered = it }
            })
            return when {
                result == HandoverOutcome.NotSignedIn -> TvAuthorization.SignInFailed(ConnectionError.NotSignedIn)
                delivered && result == HandoverOutcome.Sent -> TvAuthorization.Delivered
                else -> TvAuthorization.NotDelivered
            }
        } finally {
            // Also on cancel (the person pressed Cancel mid-wait): revoke what exists, then clear regardless.
            withContext(NonCancellable) {
                runCatching { if (store.load() != null) connection.signOut() }
                store.clear()
            }
        }
    }
}

/** A credential held in memory only; never persisted. */
internal class EphemeralCredentialStore : ChatGptCredentialStore {
    private var value: ChatGptCredential? = null
    override suspend fun load(): ChatGptCredential? = value
    override suspend fun save(credential: ChatGptCredential) { value = credential }
    override suspend fun clear() { value = null }
}

/**
 * The install record of this one authorization. With a known [seedClientId] it starts as a fresh host id plus that
 * client (no second registration); without one it starts empty and the connection makes its own.
 */
internal class EphemeralInstallStore(seedClientId: String?, newHostId: () -> String) : SiwcInstallStore {
    private var record: SiwcInstallRecord? = seedClientId?.let { SiwcInstallRecord(newHostId(), it) }
    override suspend fun read(): SiwcInstallRecord? = record
    override suspend fun write(record: SiwcInstallRecord) { this.record = record }
}
