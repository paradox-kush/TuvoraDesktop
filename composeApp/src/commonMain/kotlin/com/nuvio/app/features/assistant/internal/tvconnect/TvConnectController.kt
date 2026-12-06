package com.nuvio.app.features.assistant.internal.tvconnect

import com.nuvio.app.features.assistant.api.DeliverStatus
import com.nuvio.app.features.assistant.api.OpenTvPairing
import com.nuvio.app.features.assistant.api.PairingCrypto
import com.nuvio.app.features.assistant.api.RelayFailure
import com.nuvio.app.features.assistant.api.RelayResult
import com.nuvio.app.features.assistant.api.TvAuthorization
import com.nuvio.app.features.assistant.api.TvAuthorizer
import com.nuvio.app.features.assistant.api.TvPairingRelayPort
import com.nuvio.app.features.assistant.connection.api.ChatGptHandoverRecord
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.ConnectFailure
import com.nuvio.app.features.assistant.internal.pairing.EnvelopeResult
import com.nuvio.app.features.assistant.internal.pairing.PairingCodes
import com.nuvio.app.features.assistant.internal.pairing.PairingCredentialJson
import com.nuvio.app.features.assistant.internal.pairing.PairingEnvelope
import com.nuvio.app.features.iptv.BoundedLoad
import com.nuvio.app.features.iptv.LoadOutcome
import com.nuvio.app.features.iptv.LoadStatus
import com.nuvio.app.features.iptv.LoadSurface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why a connection did not happen. Every one says nothing was connected; [retryable] ones offer Retry (DR-46). */
internal sealed interface TvConnectFailure {
    /** The ChatGPT sign-in did not finish ([reason] picks the AssistantCopy line). */
    data class SignIn(val reason: ConnectFailure) : TvConnectFailure
    data object Expired : TvConnectFailure
    data object AlreadyConnected : TvConnectFailure
    data object Unreachable : TvConnectFailure
    data object Refused : TvConnectFailure
    data object NotSignedIn : TvConnectFailure

    val retryable: Boolean
        get() = when (this) {
            is SignIn -> reason != ConnectFailure.NOT_ELIGIBLE && reason != ConnectFailure.NO_SECURE_STORAGE
            Unreachable, Refused -> true
            Expired, AlreadyConnected, NotSignedIn -> false
        }
}

internal sealed interface TvConnectStep {
    /** Looking for open TVs: [status] carries its own deadline; past it the page shows the failure (BoundedLoad). */
    data class Listing(val status: LoadStatus) : TvConnectStep
    /** The list (maybe empty) and the typed-code box. */
    data class Choose(val pairings: List<OpenTvPairing>, val typed: String = "", val codeNotFound: Boolean = false) : TvConnectStep
    /** "Connect ChatGPT to ‹TV›?" with the code large. */
    data class Confirm(val pairing: OpenTvPairing) : TvConnectStep
    /** The second ChatGPT authorization is open in the browser (its own 5-minute wait); then it sends. */
    data class Authorizing(val pairing: OpenTvPairing, val sinceMs: Long, val sending: Boolean = false) : TvConnectStep
    data class Sent(val tvLabel: String) : TvConnectStep
    data class Failed(val pairing: OpenTvPairing?, val failure: TvConnectFailure) : TvConnectStep
}

/**
 * Desktop as the code path's signer (PAIRING_CONTRACT §1, §4): list this account's open TVs → pick one or type its
 * code → confirm → a NEW ChatGPT authorization ([TvAuthorizer], never this computer's own session) → seal to the
 * TV's key → deliver once → the authorizer wipes every copy. Pure orchestration over ports: no I/O of its own, no UI.
 *
 * The code path trusts our server for the TV's key (§4); the screen's privacy line says exactly that.
 */
internal class TvConnectController(
    private val relay: TvPairingRelayPort,
    private val authorizer: TvAuthorizer,
    private val crypto: PairingCrypto,
    private val scope: CoroutineScope,
    /** The clock the page's deadlines are measured on (also read by the screen's own wait backstop). */
    val nowMs: () -> Long,
    private val retryDelaysMs: List<Long> = listOf(1_000, 3_000),
) {
    private val _step = MutableStateFlow<TvConnectStep>(TvConnectStep.Listing(BoundedLoad.begin(LoadSurface.SETTINGS, nowMs())))
    val step: StateFlow<TvConnectStep> = _step.asStateFlow()

    private var work: Job? = null

    /** Opens the page: loads the open TVs. Call once when it appears; again for "Check again" / Retry. */
    fun load() {
        work?.cancel()
        _step.value = TvConnectStep.Listing(BoundedLoad.begin(LoadSurface.SETTINGS, nowMs()))
        work = scope.launch {
            val outcome = BoundedLoad.run(LoadSurface.SETTINGS, isEmpty = { it is RelayResult.Ok && it.value.isEmpty() }) { relay.listOpen() }
            _step.value = when (outcome) {
                is LoadOutcome.Failed -> TvConnectStep.Listing(LoadStatus.Failed(outcome.timedOut))
                is LoadOutcome.Loaded, is LoadOutcome.Empty -> when (val r = outcome.valueOrNull()!!) {
                    is RelayResult.Ok -> TvConnectStep.Choose(r.value.filter { it.expiresAtMs > nowMs() })
                    is RelayResult.Failed -> if (r.failure == RelayFailure.NOT_SIGNED_IN) TvConnectStep.Failed(null, TvConnectFailure.NotSignedIn)
                        else TvConnectStep.Listing(LoadStatus.Failed(timedOut = false))
                }
            }
        }
    }

    fun typeCode(text: String) {
        _step.update { if (it is TvConnectStep.Choose) it.copy(typed = text.take(8), codeNotFound = false) else it }
    }

    /** The typed code, matched against the open TVs this account has (never against anything else). */
    fun submitCode() {
        val s = _step.value as? TvConnectStep.Choose ?: return
        val code = PairingCodes.normalize(s.typed)
        val match = code?.let { c -> s.pairings.firstOrNull { it.code.equals(c, ignoreCase = true) } }
        if (match == null) _step.value = s.copy(codeNotFound = true) else _step.value = TvConnectStep.Confirm(match)
    }

    fun pick(pairingId: String) {
        val s = _step.value as? TvConnectStep.Choose ?: return
        s.pairings.firstOrNull { it.id == pairingId }?.let { _step.value = TvConnectStep.Confirm(it) }
    }

    /** Back from Confirm / Failed to the list (re-read: the TV may have a new code). */
    fun back() {
        cancelWork()
        load()
    }

    /** Cancel while the browser sign-in is open: the authorizer's `finally` wipes whatever it made. */
    fun cancel() {
        cancelWork()
        val p = (_step.value as? TvConnectStep.Authorizing)?.pairing
        if (p != null) _step.value = TvConnectStep.Confirm(p) else load()
    }

    /** "Continue with ChatGPT" (and Retry): the second authorization, then seal and deliver. */
    fun confirm() {
        val pairing = when (val s = _step.value) {
            is TvConnectStep.Confirm -> s.pairing
            is TvConnectStep.Failed -> s.pairing ?: return
            else -> return
        }
        if (nowMs() >= pairing.expiresAtMs) { _step.value = TvConnectStep.Failed(pairing, TvConnectFailure.Expired); return }
        work?.cancel()
        _step.value = TvConnectStep.Authorizing(pairing, nowMs())
        work = scope.launch { run(pairing) }
    }

    fun retry() = confirm()

    /** Page closed: nothing may keep running (the authorizer wipes on cancel). */
    fun dispose() = cancelWork()

    private fun cancelWork() {
        work?.cancel()
        work = null
    }

    private suspend fun run(pairing: OpenTvPairing) {
        var delivery: DeliverStatus? = null
        var relayFailure: RelayFailure? = null
        var refused = false
        val result = authorizer.authorize { record ->
                _step.update { if (it is TvConnectStep.Authorizing) it.copy(sending = true) else it }
                when (val outcome = deliverOnce(pairing, record)) {
                    is Delivery.Done -> { delivery = outcome.status; outcome.status == DeliverStatus.DELIVERED }
                    is Delivery.RelayDown -> { relayFailure = outcome.failure; false }
                    Delivery.Refused -> { refused = true; false }
                }
        }
        _step.value = when (result) {
            TvAuthorization.Delivered -> TvConnectStep.Sent(pairing.tvLabel)
            is TvAuthorization.SignInFailed -> TvConnectStep.Failed(pairing, TvConnectFailure.SignIn(AssistantChatController.connectFailure(result.error)))
            TvAuthorization.NotDelivered -> TvConnectStep.Failed(
                pairing,
                when {
                    relayFailure == RelayFailure.NOT_SIGNED_IN -> TvConnectFailure.NotSignedIn
                    relayFailure != null -> TvConnectFailure.Unreachable
                    refused || delivery == DeliverStatus.INVALID_ENVELOPE -> TvConnectFailure.Refused
                    delivery == DeliverStatus.ALREADY_DELIVERED -> TvConnectFailure.AlreadyConnected
                    delivery == DeliverStatus.NOT_FOUND -> TvConnectFailure.Expired
                    else -> TvConnectFailure.Unreachable
                },
            )
        }
    }

    private sealed interface Delivery {
        data class Done(val status: DeliverStatus) : Delivery
        data class RelayDown(val failure: RelayFailure) : Delivery
        data object Refused : Delivery
    }

    /** Seals to the TV's key and delivers; a network failure is tried again a bounded number of times, then reported. */
    private suspend fun deliverOnce(pairing: OpenTvPairing, record: ChatGptHandoverRecord): Delivery {
        val envelope = when (val sealed = PairingEnvelope.seal(crypto, pairing.tvPublicKey, pairing.id, PairingCredentialJson.encode(record))) {
            is EnvelopeResult.Ok -> sealed.value
            is EnvelopeResult.Refused -> return Delivery.Refused
        }
        var last = RelayFailure.UNREACHABLE
        for (attempt in 0..retryDelaysMs.size) {
            when (val r = relay.deliver(pairing.id, envelope)) {
                is RelayResult.Ok -> return Delivery.Done(r.value)
                is RelayResult.Failed -> {
                    last = r.failure
                    if (r.failure == RelayFailure.NOT_SIGNED_IN) break
                }
            }
            retryDelaysMs.getOrNull(attempt)?.let { delay(it) }
        }
        return Delivery.RelayDown(last)
    }
}
