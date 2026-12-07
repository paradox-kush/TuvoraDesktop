package com.nuvio.app.features.assistant.tvconnect

import com.nuvio.app.features.assistant.api.DeliverStatus
import com.nuvio.app.features.assistant.api.OpenTvPairing
import com.nuvio.app.features.assistant.api.RelayFailure
import com.nuvio.app.features.assistant.api.RelayResult
import com.nuvio.app.features.assistant.api.TvAuthorization
import com.nuvio.app.features.assistant.api.TvAuthorizer
import com.nuvio.app.features.assistant.api.TvPairingRelayPort
import com.nuvio.app.features.assistant.connection.api.ChatGptHandoverRecord
import com.nuvio.app.features.assistant.connection.api.ConnectionError
import com.nuvio.app.features.assistant.connection.internal.Base64Url
import com.nuvio.app.features.assistant.internal.chat.ConnectFailure
import com.nuvio.app.features.assistant.internal.pairing.EnvelopeResult
import com.nuvio.app.features.assistant.internal.pairing.PairingCredentialJson
import com.nuvio.app.features.assistant.internal.pairing.PairingEnvelope
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectController
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectFailure
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectStep
import com.nuvio.app.features.assistant.pairing.FakePairingCrypto
import com.nuvio.app.features.iptv.BoundedLoad
import com.nuvio.app.features.iptv.LoadStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TvConnectControllerTest {
    private val crypto = FakePairingCrypto()
    private val tvKey = crypto.generateKeyPair()
    private val tv = OpenTvPairing(
        id = "00112233-4455-6677-8899-aabbccddeeff",
        tvLabel = "Living room",
        tvPublicKey = Base64Url.encode(tvKey.publicKey),
        code = "4F7K",
        expiresAtMs = 10 * 60_000L,
    )
    private val record = ChatGptHandoverRecord(
        clientId = "oaiapp_test", accessToken = "tv-access", refreshToken = "tv-refresh", expiresAtEpochSeconds = 99, email = "a@b.test",
    )

    private class FakeRelay(var list: RelayResult<List<OpenTvPairing>>, var deliver: () -> RelayResult<DeliverStatus>) : TvPairingRelayPort {
        val delivered = mutableListOf<Pair<String, String>>()
        var listCalls = 0
        override suspend fun listOpen(): RelayResult<List<OpenTvPairing>> { listCalls++; return list }
        override suspend fun deliver(pairingId: String, envelope: String): RelayResult<DeliverStatus> {
            delivered += pairingId to envelope
            return deliver()
        }
    }

    private class FakeAuthorizer(var outcome: TvAuthorization? = null, var record: ChatGptHandoverRecord? = null) : TvAuthorizer {
        var calls = 0
        var wiped = 0
        var sawCancel = false
        override suspend fun authorize(deliver: suspend (ChatGptHandoverRecord) -> Boolean): TvAuthorization {
            calls++
            try {
                // No record: a sign-in that ends without a grant returns its outcome; with no outcome either, it never finishes.
                if (record == null) return outcome ?: awaitCancellation()
                val ok = deliver(record!!)
                return outcome ?: if (ok) TvAuthorization.Delivered else TvAuthorization.NotDelivered
            } catch (e: kotlinx.coroutines.CancellationException) {
                sawCancel = true
                throw e
            } finally {
                withContext(NonCancellable) { wiped++ }
            }
        }
    }

    private fun TestScope.controller(relay: FakeRelay, authorizer: FakeAuthorizer, now: () -> Long = { 1_000L }) =
        TvConnectController(relay, authorizer, crypto, CoroutineScope(StandardTestDispatcher(testScheduler)), now, retryDelaysMs = listOf(10, 10))

    private fun ok(vararg p: OpenTvPairing) = RelayResult.Ok(p.toList())

    @Test
    fun listsOnlyTvsStillWithinTheirFiveMinutes() = runTest {
        val old = tv.copy(id = "11111111-4455-6677-8899-aabbccddeeff", expiresAtMs = 500L)
        val c = controller(FakeRelay(ok(tv, old)) { error("no") }, FakeAuthorizer())
        c.load(); advanceUntilIdle()
        assertEquals(TvConnectStep.Choose(listOf(tv)), c.step.value)
    }

    @Test
    fun noOpenTvIsAnEmptyChoiceNotAFailure() = runTest {
        val c = controller(FakeRelay(ok()) { error("no") }, FakeAuthorizer())
        c.load(); advanceUntilIdle()
        assertEquals(TvConnectStep.Choose(emptyList()), c.step.value)
    }

    @Test
    fun aListThatFailsIsFailedWithRetryNeverEmpty() = runTest {
        val relay = FakeRelay(RelayResult.Failed(RelayFailure.UNREACHABLE)) { error("no") }
        val c = controller(relay, FakeAuthorizer())
        c.load(); advanceUntilIdle()
        assertEquals(TvConnectStep.Listing(LoadStatus.Failed(timedOut = false)), c.step.value)
        relay.list = ok(tv)
        c.load(); advanceUntilIdle()
        assertEquals(TvConnectStep.Choose(listOf(tv)), c.step.value)
    }

    @Test
    fun aListThatNeverAnswersEndsAtItsDeadline() = runTest {
        BoundedLoad.stallOverrideMsForTests = 50
        try {
            val relay = object : TvPairingRelayPort {
                override suspend fun listOpen(): RelayResult<List<OpenTvPairing>> = awaitCancellation()
                override suspend fun deliver(pairingId: String, envelope: String) = error("no")
            }
            val c = TvConnectController(relay, FakeAuthorizer(), crypto, CoroutineScope(StandardTestDispatcher(testScheduler)), { 1_000L })
            c.load(); advanceUntilIdle()
            assertEquals(TvConnectStep.Listing(LoadStatus.Failed(timedOut = true)), c.step.value)
        } finally {
            BoundedLoad.stallOverrideMsForTests = null
        }
    }

    @Test
    fun noTuvoraSessionSaysSoInsteadOfListingNothing() = runTest {
        val c = controller(FakeRelay(RelayResult.Failed(RelayFailure.NOT_SIGNED_IN)) { error("no") }, FakeAuthorizer())
        c.load(); advanceUntilIdle()
        assertEquals(TvConnectStep.Failed(null, TvConnectFailure.NotSignedIn), c.step.value)
    }

    @Test
    fun aTypedCodeFindsItsTvForgivingCaseSpacesAndLookalikes() = runTest {
        val zero = tv.copy(code = "0A1B")
        val c = controller(FakeRelay(ok(zero)) { error("no") }, FakeAuthorizer())
        c.load(); advanceUntilIdle()
        c.typeCode("oa 1b"); c.submitCode()
        assertEquals(TvConnectStep.Confirm(zero), c.step.value)
    }

    @Test
    fun aCodeNoTvShowsIsRefusedAndNothingStarts() = runTest {
        val auth = FakeAuthorizer()
        val c = controller(FakeRelay(ok(tv)) { error("no") }, auth)
        c.load(); advanceUntilIdle()
        c.typeCode("ZZZZ"); c.submitCode()
        assertEquals(true, (c.step.value as TvConnectStep.Choose).codeNotFound)
        c.typeCode("12"); assertFalse((c.step.value as TvConnectStep.Choose).codeNotFound, "typing clears the message")
        assertEquals(0, auth.calls)
    }

    @Test
    fun theHappyPathSealsToTheTvsKeyDeliversOnceAndWipes() = runTest {
        val relay = FakeRelay(ok(tv)) { RelayResult.Ok(DeliverStatus.DELIVERED) }
        val auth = FakeAuthorizer(record = record)
        val c = controller(relay, auth)
        c.load(); advanceUntilIdle()
        c.pick(tv.id); c.confirm(); advanceUntilIdle()

        assertEquals(TvConnectStep.Sent("Living room"), c.step.value)
        val (id, envelope) = relay.delivered.single()
        assertEquals(tv.id, id)
        val plain = (PairingEnvelope.open(crypto, tvKey, tv.id, envelope) as EnvelopeResult.Ok).value
        assertEquals(record, PairingCredentialJson.decode(plain), "only the TV's key opens the credential it was sent")
        assertEquals(1, auth.wiped, "the authorizer's wipe ran")
    }

    private fun failureOf(status: DeliverStatus): TvConnectFailure {
        var out: TvConnectFailure? = null
        runTest {
            val c = controller(FakeRelay(ok(tv)) { RelayResult.Ok(status) }, FakeAuthorizer(record = record))
            c.load(); advanceUntilIdle(); c.pick(tv.id); c.confirm(); advanceUntilIdle()
            out = (c.step.value as TvConnectStep.Failed).failure
        }
        return out!!
    }

    @Test
    fun everyRelayStatusMapsToAClearOutcome() {
        assertEquals(TvConnectFailure.AlreadyConnected, failureOf(DeliverStatus.ALREADY_DELIVERED))
        assertEquals(TvConnectFailure.Expired, failureOf(DeliverStatus.NOT_FOUND))
        assertEquals(TvConnectFailure.Refused, failureOf(DeliverStatus.INVALID_ENVELOPE))
        assertTrue(TvConnectFailure.Refused.retryable)
        assertFalse(TvConnectFailure.AlreadyConnected.retryable, "nothing to retry: it is connected")
        assertFalse(TvConnectFailure.Expired.retryable, "the TV must show a new code")
    }

    @Test
    fun anUnreachableRelayIsTriedAgainBoundedlyThenReportedWithRetry() = runTest {
        val relay = FakeRelay(ok(tv)) { RelayResult.Failed(RelayFailure.UNREACHABLE) }
        val c = controller(relay, FakeAuthorizer(record = record))
        c.load(); advanceUntilIdle(); c.pick(tv.id); c.confirm(); advanceUntilIdle()
        assertEquals(TvConnectStep.Failed(tv, TvConnectFailure.Unreachable), c.step.value)
        assertEquals(3, relay.delivered.size, "first try plus two retries, no more")
        assertTrue(TvConnectFailure.Unreachable.retryable)
    }

    @Test
    fun aRelayThatRecoversMidRetriesStillDelivers() = runTest {
        var n = 0
        val relay = FakeRelay(ok(tv)) { if (++n < 3) RelayResult.Failed(RelayFailure.UNREACHABLE) else RelayResult.Ok(DeliverStatus.DELIVERED) }
        val c = controller(relay, FakeAuthorizer(record = record))
        c.load(); advanceUntilIdle(); c.pick(tv.id); c.confirm(); advanceUntilIdle()
        assertEquals(TvConnectStep.Sent("Living room"), c.step.value)
    }

    @Test
    fun aSignInThatDoesNotFinishNeverTouchesTheRelayAndOffersRetryWhereItCanHelp() = runTest {
        val relay = FakeRelay(ok(tv)) { error("must not deliver") }
        val auth = FakeAuthorizer(outcome = TvAuthorization.SignInFailed(ConnectionError.SignIn.TimedOut))
        val c = controller(relay, auth)
        c.load(); advanceUntilIdle(); c.pick(tv.id); c.confirm(); advanceUntilIdle()
        val failed = c.step.value as TvConnectStep.Failed
        assertEquals(TvConnectFailure.SignIn(ConnectFailure.TIMED_OUT), failed.failure)
        assertTrue(failed.failure.retryable)
        assertTrue(relay.delivered.isEmpty())
        assertFalse(TvConnectFailure.SignIn(ConnectFailure.NOT_ELIGIBLE).retryable, "E1: retrying cannot help")
    }

    @Test
    fun aCodeThatRanOutBeforeConfirmStartsNoSignIn() = runTest {
        var now = 1_000L
        val auth = FakeAuthorizer(record = record)
        val c = controller(FakeRelay(ok(tv)) { error("no") }, auth) { now }
        c.load(); advanceUntilIdle(); c.pick(tv.id)
        now = tv.expiresAtMs + 1
        c.confirm(); advanceUntilIdle()
        assertEquals(TvConnectStep.Failed(tv, TvConnectFailure.Expired), c.step.value)
        assertEquals(0, auth.calls)
    }

    @Test
    fun cancellingWhileTheBrowserIsOpenStopsTheAuthorizationAndWipes() = runTest {
        val auth = FakeAuthorizer(record = null) // waits for the browser forever
        val c = controller(FakeRelay(ok(tv)) { error("no") }, auth)
        c.load(); advanceUntilIdle(); c.pick(tv.id); c.confirm(); advanceUntilIdle()
        assertIs<TvConnectStep.Authorizing>(c.step.value)
        c.cancel(); advanceUntilIdle()
        assertTrue(auth.sawCancel)
        assertEquals(1, auth.wiped)
        assertEquals(TvConnectStep.Confirm(tv), c.step.value)
    }

    @Test
    fun leavingThePageWhileSigningInAlsoWipes() = runTest {
        val auth = FakeAuthorizer(record = null)
        val c = controller(FakeRelay(ok(tv)) { error("no") }, auth)
        c.load(); advanceUntilIdle(); c.pick(tv.id); c.confirm(); advanceUntilIdle()
        c.dispose(); advanceUntilIdle()
        assertEquals(1, auth.wiped)
        assertNotNull(c.step.value)
    }
}
