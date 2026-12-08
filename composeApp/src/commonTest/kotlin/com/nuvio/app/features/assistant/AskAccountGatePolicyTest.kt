package com.nuvio.app.features.assistant

import com.nuvio.app.features.assistant.api.FailureAction
import com.nuvio.app.features.assistant.api.FailureCopy
import com.nuvio.app.features.assistant.api.RetryRule
import com.nuvio.app.features.assistant.api.ToolsError
import com.nuvio.app.features.assistant.internal.AskAccountGatePolicy
import com.nuvio.app.features.assistant.internal.AskChatPage
import com.nuvio.app.features.assistant.internal.ConnectionFailurePolicy
import com.nuvio.app.features.assistant.internal.chat.ConnectionUi
import com.nuvio.app.features.assistant.internal.ui.AssistantCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** DR-56 F17: Ask is offered without a Tuvora account, and says what is needed before it spends a request. */
class AskAccountGatePolicyTest {
    @Test
    fun `no Tuvora session shows the gate whatever the ChatGPT connection is`() {
        assertEquals(AskChatPage.Gate, AskAccountGatePolicy.page(false, ConnectionUi.SignedOut), "signed out of ChatGPT")
        assertEquals(AskChatPage.Gate, AskAccountGatePolicy.page(false, ConnectionUi.SignedIn("me@example.com")), "connected to ChatGPT")
    }

    @Test
    fun `a Tuvora session goes on to connect or chat as before`() {
        assertEquals(AskChatPage.Connect, AskAccountGatePolicy.page(true, ConnectionUi.SignedOut), "connect")
        assertEquals(AskChatPage.Chat, AskAccountGatePolicy.page(true, ConnectionUi.SignedIn("me@example.com")), "chat")
    }

    @Test
    fun `a missing Tuvora session is its own failure - not Tuvora being down and never Retry`() {
        val failure = ConnectionFailurePolicy.tools(ToolsError.NotSignedInToTuvora)
        assertEquals(FailureCopy.T9_NEEDS_TUVORA_ACCOUNT, failure.copy, "the old mapping said T2 Tuvora is down")
        assertEquals(listOf(FailureAction.SIGN_IN_TO_TUVORA), failure.actions, "one action")
        assertEquals(RetryRule.Never, failure.retry, "retry cannot help")
    }

    @Test
    fun `the gate and the failure card say Sign in to Tuvora and never claim Tuvora is down`() {
        assertEquals("Ask needs a Tuvora account", AssistantCopy.failureTitle(FailureCopy.T9_NEEDS_TUVORA_ACCOUNT), "title")
        assertEquals("Sign in to Tuvora", AssistantCopy.action(FailureAction.SIGN_IN_TO_TUVORA), "action")
        val body = AssistantCopy.failureBody(FailureCopy.T9_NEEDS_TUVORA_ACCOUNT, null)
        assertFalse("on our side" in body || "didn't answer" in body, "nothing is wrong on our side")
    }
}
