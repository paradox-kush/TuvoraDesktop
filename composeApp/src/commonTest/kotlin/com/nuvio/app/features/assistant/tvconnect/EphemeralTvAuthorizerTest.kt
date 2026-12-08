package com.nuvio.app.features.assistant.tvconnect

import com.nuvio.app.features.assistant.api.TvAuthorization
import com.nuvio.app.features.assistant.connection.FakeCrypto
import com.nuvio.app.features.assistant.connection.FakeJws
import com.nuvio.app.features.assistant.connection.MemoryCredentialStore
import com.nuvio.app.features.assistant.connection.MemoryInstallStore
import com.nuvio.app.features.assistant.connection.TestJwt
import com.nuvio.app.features.assistant.connection.credential
import com.nuvio.app.features.assistant.connection.form
import com.nuvio.app.features.assistant.connection.json
import com.nuvio.app.features.assistant.connection.api.BrowserLauncher
import com.nuvio.app.features.assistant.connection.api.ChatGptCredentialStore
import com.nuvio.app.features.assistant.connection.api.ConnectionError
import com.nuvio.app.features.assistant.connection.api.LoopbackCallback
import com.nuvio.app.features.assistant.connection.api.LoopbackListener
import com.nuvio.app.features.assistant.connection.api.SiwcInstallRecord
import com.nuvio.app.features.assistant.connection.api.SiwcInstallStore
import com.nuvio.app.features.assistant.connection.internal.ConnectionPlatform
import com.nuvio.app.features.assistant.connection.internal.EphemeralTvAuthorizer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The signer's second authorization never touches the device's own ChatGPT session and leaves no copy (§1, §6). */
class EphemeralTvAuthorizerTest {
    private class Rig(val answer: Boolean = true) : BrowserLauncher, LoopbackListener {
        var nonce = ""
        private val result = CompletableDeferred<Map<String, String>>()
        override fun open(url: String): Boolean {
            val p = url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            nonce = p.getValue("nonce")
            if (answer) result.complete(mapOf("state" to p.getValue("state"), "code" to "code-1", "client_id" to "oaiapp_test"))
            return true
        }
        override fun bind(): Result<LoopbackCallback> = Result.success(object : LoopbackCallback {
            override suspend fun await(): Map<String, String> = if (result.isCompleted) result.await() else awaitCancellation()
            override fun dispose() {}
        })
    }

    private class Env(val rig: Rig = Rig()) {
        val desktopSession = credential()
        val desktopStore = MemoryCredentialStore(desktopSession)
        val desktopInstall = MemoryInstallStore(SiwcInstallRecord("urn:uuid:desktop-own-host", "oaiapp_test"))
        val revokes = mutableListOf<Map<String, String>>()
        var tokenForms = mutableListOf<Map<String, String>>()
        var temp: ChatGptCredentialStore? = null
        var tempInstall: SiwcInstallStore? = null
        val http = HttpClient(MockEngine { req ->
            when (req.url.toString()) {
                "https://auth.openai.com/api/accounts/oauth/token" -> {
                    tokenForms += req.form()
                    json("""{"access_token":"tv-access","refresh_token":"tv-refresh","id_token":"${TestJwt.idToken(rig.nonce)}","expires_in":3600,"scope":"openid profile email offline_access resource.invoke chatgpt.tokens.use.direct","token_type":"Bearer"}""")
                }
                "https://auth.openai.com/.well-known/openid-configuration" -> json(TestJwt.DISCOVERY)
                "https://auth.openai.com/jwks" -> json(TestJwt.JWKS)
                "https://auth.openai.com/revoke" -> { revokes += req.form(); json("") }
                else -> error("unexpected ${req.url}")
            }
        })
        val crypto = FakeCrypto()
        val authorizer = EphemeralTvAuthorizer(
            platformWith = { creds, install ->
                temp = creds; tempInstall = install
                ConnectionPlatform(http, creds, install, crypto, FakeJws, rig, rig) { TestJwt.NOW }
            },
            crypto = crypto,
            issuedClientId = { desktopInstall.value?.issuedClientId },
            signInWait = 1.minutes,
            revokeBackoffMillis = listOf(1),
        )
    }

    @Test
    fun aDeliveredAuthorizationLeavesDesktopsOwnSessionUntouchedAndNoCopyAnywhere() = runTest {
        val env = Env()
        var handed: String? = null
        val result = env.authorizer.authorize { record -> handed = record.refreshToken; true }

        assertEquals(TvAuthorization.Delivered, result)
        assertEquals("tv-refresh", handed, "the TV gets the NEW grant")
        assertEquals(env.desktopSession, env.desktopStore.value, "Desktop's stored credential is unchanged")
        assertEquals(0, env.desktopStore.saves + env.desktopStore.clears, "and was never written or cleared")
        assertEquals(SiwcInstallRecord("urn:uuid:desktop-own-host", "oaiapp_test"), env.desktopInstall.value, "install record unchanged")
        assertNull(env.temp!!.load(), "no temp copy remains")
        assertTrue(env.revokes.isEmpty(), "a delivered grant now belongs to the TV: it is not revoked")
        assertEquals("oaiapp_test", env.tokenForms.single()["client_id"], "the issued client is reused, no second registration")
        val tempHost = env.tempInstall!!.read()!!.extAgentHostId
        assertTrue(tempHost != "urn:uuid:desktop-own-host", "a fresh host id, not Desktop's own")
    }

    @Test
    fun aDeliveryThatFailsRevokesTheNewGrantAndWipesTheCopy() = runTest {
        val env = Env()
        val result = env.authorizer.authorize { false }
        assertEquals(TvAuthorization.NotDelivered, result)
        assertEquals("tv-refresh", env.revokes.single()["token"], "the grant made for the TV is revoked")
        assertNull(env.temp!!.load())
        assertEquals(env.desktopSession, env.desktopStore.value)
    }

    @Test
    fun aDeliverThatThrowsStillWipesAndRevokes() = runTest {
        val env = Env()
        runCatching { env.authorizer.authorize { error("relay blew up") } }
        assertNull(env.temp!!.load())
        assertEquals(1, env.revokes.size)
    }

    @Test
    fun aSignInThatDoesNotFinishCreatesNothing() = runTest {
        val env = Env(Rig(answer = false))
        val result = env.authorizer.authorize { true }
        assertEquals(TvAuthorization.SignInFailed(ConnectionError.SignIn.TimedOut), result)
        assertNull(env.temp!!.load())
        assertTrue(env.revokes.isEmpty())
        assertEquals(env.desktopSession, env.desktopStore.value)
    }

    @Test
    fun cancellingDuringTheDeliveryWipesAndRevokes() = runTest {
        val env = Env()
        val entered = CompletableDeferred<Unit>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            env.authorizer.authorize { entered.complete(Unit); awaitCancellation() }
        }
        entered.await()
        job.cancel()
        job.join()
        assertNull(env.temp!!.load())
        assertEquals("tv-refresh", env.revokes.single()["token"])
        assertNotNull(env.desktopStore.value)
    }
}
