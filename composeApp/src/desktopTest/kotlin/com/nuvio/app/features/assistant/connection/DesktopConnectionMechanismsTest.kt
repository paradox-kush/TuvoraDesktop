package com.nuvio.app.features.assistant.connection

import com.nuvio.app.core.storage.FileKeyProvider
import com.nuvio.app.core.storage.MasterKeyProvider
import com.nuvio.app.core.storage.MasterKeyVault
import com.nuvio.app.core.storage.SealedFileStore
import com.nuvio.app.features.assistant.connection.api.SecureStorageUnavailableException
import com.nuvio.app.features.assistant.connection.internal.Base64Url
import com.nuvio.app.features.assistant.connection.internal.DesktopBrowserLauncher
import com.nuvio.app.features.assistant.connection.internal.DesktopChatGptCredentialStore
import com.nuvio.app.features.assistant.connection.internal.DesktopLoopbackListener
import com.nuvio.app.features.assistant.connection.internal.JvmAuthCrypto
import com.nuvio.app.features.assistant.connection.internal.JvmJwsVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopConnectionMechanismsTest {
    private val dir = Files.createTempDirectory("tuvora-assistant-test")

    @AfterTest
    fun cleanup() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun s256MatchesTheRfc7636Vector() {
        // RFC 7636 appendix B: the octets, their base64url verifier, and its S256 challenge.
        val octets = intArrayOf(
            116, 24, 223, 180, 151, 153, 224, 37, 79, 250, 96, 125, 216, 173, 187, 186,
            22, 212, 37, 77, 105, 214, 191, 240, 91, 88, 5, 88, 83, 132, 141, 121,
        ).map { it.toByte() }.toByteArray()
        val verifier = Base64Url.encode(octets)
        assertEquals("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", verifier)
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Base64Url.encode(JvmAuthCrypto.sha256(verifier.encodeToByteArray())))
    }

    @Test
    fun rs256VerifiesAGoodSignatureAndRejectsATamperedOne() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val input = "header.claims".encodeToByteArray()
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(input); sign() }
        val pub = pair.public as RSAPublicKey
        fun BigInteger.unsigned() = toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        val n = pub.modulus.unsigned()
        val e = pub.publicExponent.unsigned()
        assertTrue(JvmJwsVerifier.verifyRs256(input, sig, n, e))
        assertFalse(JvmJwsVerifier.verifyRs256("header.other".encodeToByteArray(), sig, n, e))
        assertFalse(JvmJwsVerifier.verifyRs256(input, sig, byteArrayOf(1, 2, 3), e), "garbage key → false, never a throw")
    }

    @Test
    fun theBrowserIsOpenedByTheOsNeverAShell() {
        val url = "https://auth.openai.com/api/accounts/authorize?a=1&b=2"
        assertEquals(listOf("/usr/bin/open", url), DesktopBrowserLauncher.commandFor("Mac OS X", url))
        assertEquals(listOf("rundll32", "url.dll,FileProtocolHandler", url), DesktopBrowserLauncher.commandFor("Windows 11", url))
        assertEquals(listOf("xdg-open", url), DesktopBrowserLauncher.commandFor("Linux", url))
        assertFalse(DesktopBrowserLauncher("Linux") { true }.open("file:///etc/passwd"), "only https URLs are opened")
    }

    @Test
    fun theLoopbackListenerAnswersTheCallbackAndIgnoresOtherPaths() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val bound = DesktopLoopbackListener(port = port).bind().getOrThrow()
        try {
            val waiting = async(Dispatchers.IO) { withTimeout(10_000) { bound.await() } }
            assertEquals(404, get("http://127.0.0.1:$port/favicon.ico"))
            assertEquals(200, get("http://127.0.0.1:$port/auth/callback?state=S%2B1&code=c&client_id=oaiapp_x&code=second"))
            assertEquals(mapOf("state" to "S+1", "code" to "c", "client_id" to "oaiapp_x"), waiting.await())
            assertTrue(DesktopLoopbackListener(port = port).bind().isFailure, "a second bind on a taken port fails")
        } finally {
            bound.dispose()
        }
        DesktopLoopbackListener(port = port).bind().getOrThrow().dispose() // the port is free again after dispose
    }

    private fun get(url: String): Int {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        return try { c.connectTimeout = 5_000; c.readTimeout = 5_000; c.responseCode } finally { c.disconnect() }
    }

    private class MemoryProvider(var accepts: Boolean = true) : MasterKeyProvider {
        override val name = "memory"
        var key: ByteArray? = null
        override fun load() = key
        override fun store(key: ByteArray): Boolean { if (accepts) this.key = key; return accepts }
        override fun delete() { key = null }
    }

    @Test
    fun theSessionIsSealedNeverPlaintextAndClearRemovesFileAndKey() = runBlocking {
        val provider = MemoryProvider()
        val file = dir.resolve("assistant-chatgpt.sealed")
        val store = DesktopChatGptCredentialStore(SealedFileStore(file, MasterKeyVault(listOf(provider)), "com.nuvio.assistant"))
        store.save(credential(access = "ACCESS-SECRET", refresh = "REFRESH-SECRET"))
        val onDisk = Files.readString(file)
        assertFalse(onDisk.contains("SECRET"), "tokens never touch disk readable")
        assertEquals("REFRESH-SECRET", store.load()?.refreshToken)
        store.clear()
        assertFalse(Files.exists(file))
        assertNull(provider.key)
        assertNull(store.load())
    }

    @Test
    fun noReachableSecretStoreMeansNoSessionNotAPlaintextFallback() = runBlocking {
        val store = DesktopChatGptCredentialStore(SealedFileStore(dir.resolve("s"), MasterKeyVault(listOf(MemoryProvider(accepts = false))), "x"))
        assertFailsWith<SecureStorageUnavailableException> { store.save(credential()) }
        assertFalse(Files.exists(dir.resolve("s")))
    }

    @Test
    fun theProviderListIsTheOsStoreOnlyUnlessTheDeveloperSwitchIsSet() {
        listOf("Mac OS X", "Windows 11", "Linux").forEach { os ->
            val providers = DesktopChatGptCredentialStore.providersFor(dir, os)
            assertEquals(1, providers.size, os)
            assertTrue(providers.none { it is FileKeyProvider }, "$os: no key-file fallback")
        }
        assertEquals("macOS Keychain", DesktopChatGptCredentialStore.providersFor(dir, "Mac OS X").single().name)
        assertEquals("Windows DPAPI", DesktopChatGptCredentialStore.providersFor(dir, "Windows 11").single().name)
        assertEquals("Secret Service", DesktopChatGptCredentialStore.providersFor(dir, "Linux").single().name)
        val previous = System.getProperty(MasterKeyVault.FILE_KEY_ONLY_PROPERTY)
        try {
            System.setProperty(MasterKeyVault.FILE_KEY_ONLY_PROPERTY, "true")
            assertTrue(DesktopChatGptCredentialStore.providersFor(dir, "Mac OS X").single() is FileKeyProvider)
        } finally {
            if (previous == null) System.clearProperty(MasterKeyVault.FILE_KEY_ONLY_PROPERTY) else System.setProperty(MasterKeyVault.FILE_KEY_ONLY_PROPERTY, previous)
        }
    }
}
