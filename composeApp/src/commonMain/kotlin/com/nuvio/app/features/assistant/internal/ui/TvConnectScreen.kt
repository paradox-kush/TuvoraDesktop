package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.api.OpenTvPairing
import com.nuvio.app.features.assistant.internal.chat.ConnectFailure
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectController
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectCopy
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectFailure
import com.nuvio.app.features.assistant.internal.tvconnect.TvConnectStep
import com.nuvio.app.features.iptv.BoundedLoad
import com.nuvio.app.features.iptv.LoadStatus
import kotlinx.coroutines.delay

/**
 * Settings › Assistant › Connect a TV (PATTERN §4.5, PAIRING_CONTRACT §1): pick a waiting TV or type its code, check
 * the code, then a separate ChatGPT sign-in in the browser sends the connection to the TV. Reads the controller's
 * step and calls it back; built from the panel's own upstream components, no I/O here.
 */
@Composable
internal fun TvConnectScreen(controller: TvConnectController) {
    val nowMs = controller.nowMs
    val step by controller.step.collectAsState()
    LaunchedEffect(controller) { controller.load() }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (val s = step) {
            is TvConnectStep.Listing -> Listing(s.status, controller, nowMs)
            is TvConnectStep.Choose -> Choose(s, controller)
            is TvConnectStep.Confirm -> Confirm(s.pairing, controller)
            is TvConnectStep.Authorizing -> Authorizing(s, controller)
            is TvConnectStep.Sent -> {
                Title(TvConnectCopy.sent(s.tvLabel))
                QuietButton(TvConnectCopy.BACK, onClick = controller::back, modifier = Modifier.fillMaxWidth())
            }
            is TvConnectStep.Failed -> Failed(s.failure, s.pairing != null, controller)
        }
    }
}

@Composable
private fun Listing(status: LoadStatus, controller: TvConnectController, nowMs: () -> Long) {
    // The wait ends at its deadline even if the work never returns (CLAUDE.md: every loading state has a deadline).
    var tick by remember { mutableLongStateOf(nowMs()) }
    LaunchedEffect(status) {
        if (status is LoadStatus.Loading) {
            delay((status.deadlineAtMs - nowMs()).coerceAtLeast(0) + 1)
            tick = nowMs()
        }
    }
    when (BoundedLoad.effectiveAt(status, maxOf(tick, nowMs()))) {
        is LoadStatus.Loading -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { NuvioLoadingIndicator(size = 28.dp) }
        is LoadStatus.Failed -> {
            Title(TvConnectCopy.LOAD_FAILED_TITLE)
            Body(TvConnectCopy.LOAD_FAILED_BODY)
            NuvioPrimaryButton(AssistantCopy.RETRY, onClick = controller::load)
        }
        else -> Unit
    }
}

@Composable
private fun Choose(s: TvConnectStep.Choose, controller: TvConnectController) {
    val c = MaterialTheme.nuvio.colors
    Body(TvConnectCopy.INTRO)
    if (s.pairings.isEmpty()) {
        Title(TvConnectCopy.NONE_OPEN_TITLE)
        Body(TvConnectCopy.NONE_OPEN_BODY, muted = true)
        QuietButton(TvConnectCopy.CHECK_AGAIN, onClick = controller::load, modifier = Modifier.fillMaxWidth())
    } else {
        s.pairings.forEach { tv ->
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.nuvio.shapes.compactCard).clickable { controller.pick(tv.id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tv.tvLabel, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f))
                Text(TvConnectCopy.codeShown(tv.code), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.textSecondary)
            }
        }
    }
    Text(TvConnectCopy.TYPE_CODE_LABEL, style = MaterialTheme.typography.labelMedium, color = c.textMuted)
    NuvioInputField(value = s.typed, onValueChange = controller::typeCode, placeholder = TvConnectCopy.CODE_PLACEHOLDER)
    if (s.codeNotFound) Text(TvConnectCopy.CODE_NOT_FOUND, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    QuietButton(TvConnectCopy.CONNECT, onClick = controller::submitCode, enabled = s.typed.isNotBlank(), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Confirm(tv: OpenTvPairing, controller: TvConnectController) {
    val c = MaterialTheme.nuvio.colors
    Title(AssistantCopy.pairingConfirmTitle(tv.tvLabel))
    NuvioSurfaceCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
            Text(
                TvConnectCopy.codeShown(tv.code),
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 44.sp),
                fontWeight = FontWeight.Bold,
                color = c.textPrimary,
                textAlign = TextAlign.Center,
            )
            Text(AssistantCopy.PAIRING_CHECK_CODE, style = MaterialTheme.typography.labelLarge, color = c.textMuted)
        }
    }
    Body(TvConnectCopy.CONFIRM_BODY)
    Body(TvConnectCopy.PRIVACY, muted = true)
    NuvioPrimaryButton(TvConnectCopy.CONTINUE, onClick = controller::confirm)
    QuietButton(TvConnectCopy.CANCEL, onClick = controller::back, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Authorizing(s: TvConnectStep.Authorizing, controller: TvConnectController) {
    Title(AssistantCopy.pairingConfirmTitle(s.pairing.tvLabel))
    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) { NuvioLoadingIndicator(size = 28.dp) }
    Body(if (s.sending) TvConnectCopy.SENDING else TvConnectCopy.authorizingBody(s.pairing.tvLabel))
    QuietButton(TvConnectCopy.CANCEL, onClick = controller::cancel, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Failed(failure: TvConnectFailure, hasTv: Boolean, controller: TvConnectController) {
    val (title, body) = when (failure) {
        is TvConnectFailure.SignIn -> AssistantCopy.connectFailure(
            failure.reason,
            waitMinutes = com.nuvio.app.features.assistant.internal.AssistantDeadlines.connectWaitMs(
                com.nuvio.app.features.assistant.internal.AssistantDeadlines.ConnectSurface.DESKTOP,
            ) / 60_000L,
        )
        TvConnectFailure.Expired -> AssistantCopy.PAIRING_EXPIRED to TvConnectCopy.NONE_OPEN_BODY
        TvConnectFailure.AlreadyConnected -> TvConnectCopy.ALREADY_TITLE to TvConnectCopy.ALREADY_BODY
        TvConnectFailure.Unreachable -> TvConnectCopy.UNREACHABLE_TITLE to TvConnectCopy.UNREACHABLE_BODY
        TvConnectFailure.Refused -> TvConnectCopy.REFUSED_TITLE to TvConnectCopy.REFUSED_BODY
        TvConnectFailure.NotSignedIn -> TvConnectCopy.NOT_SIGNED_IN_TITLE to TvConnectCopy.NOT_SIGNED_IN_BODY
    }
    Title(title)
    Body(body)
    if (failure.retryable && hasTv) NuvioPrimaryButton(AssistantCopy.RETRY, onClick = controller::retry)
    QuietButton(TvConnectCopy.BACK, onClick = controller::back, modifier = Modifier.fillMaxWidth())
}
