package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioPrimaryButton

/**
 * F17, owner decision A: the page the panel opens on when this device has no Tuvora session, before the ChatGPT connect
 * screens and before any request. No composer and no plan line: there is nothing to send. [chatGptConnected] adds the
 * read-only "ChatGPT: connected" line. Thin: the decision is `AskAccountGatePolicy`.
 */
@Composable
internal fun AskAccountGate(chatGptConnected: Boolean, onSignIn: () -> Unit, onNotNow: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Title(AssistantCopy.NEEDS_ACCOUNT_TITLE)
        Body(AssistantCopy.NEEDS_ACCOUNT_BODY)
        if (chatGptConnected) QuietLine(AssistantCopy.GATE_CHATGPT_CONNECTED)
        QuietLine(AssistantCopy.NEEDS_ACCOUNT_NOTE)
        NuvioPrimaryButton(AssistantCopy.SIGN_IN_TO_TUVORA, onClick = onSignIn)
        QuietButton(AssistantCopy.NOT_NOW, onClick = onNotNow, modifier = Modifier.fillMaxWidth())
    }
}
