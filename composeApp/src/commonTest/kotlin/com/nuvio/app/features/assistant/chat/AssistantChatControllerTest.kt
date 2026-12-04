package com.nuvio.app.features.assistant.chat

import com.nuvio.app.features.assistant.api.ApplyCall
import com.nuvio.app.features.assistant.api.AnswerBlock
import com.nuvio.app.features.assistant.api.AssistantHostPort
import com.nuvio.app.features.assistant.api.AssistantProfile
import com.nuvio.app.features.assistant.api.AssistantToolsPort
import com.nuvio.app.features.assistant.api.ChatHistoryStore
import com.nuvio.app.features.assistant.api.FailureCopy
import com.nuvio.app.features.assistant.api.PreviewStatus
import com.nuvio.app.features.assistant.api.Reply
import com.nuvio.app.features.assistant.api.StoredChat
import com.nuvio.app.features.assistant.api.ToolCallResponse
import com.nuvio.app.features.assistant.api.ToolCard
import com.nuvio.app.features.assistant.api.ToolKind
import com.nuvio.app.features.assistant.api.ToolManifest
import com.nuvio.app.features.assistant.api.ToolsError
import com.nuvio.app.features.assistant.api.ToolsResult
import com.nuvio.app.features.assistant.connection.api.AssistantFunctionTool
import com.nuvio.app.features.assistant.connection.api.AssistantStreamEvent
import com.nuvio.app.features.assistant.connection.api.ChatGptConnection
import com.nuvio.app.features.assistant.connection.api.ChatGptHandoverRecord
import com.nuvio.app.features.assistant.connection.api.ChatGptModel
import com.nuvio.app.features.assistant.connection.api.ConnectionError
import com.nuvio.app.features.assistant.connection.api.ConnectionResult
import com.nuvio.app.features.assistant.connection.api.ConnectionStatus
import com.nuvio.app.features.assistant.connection.api.HandoverOutcome
import com.nuvio.app.features.assistant.connection.api.HandoverTransport
import com.nuvio.app.features.assistant.connection.api.ResponsesRequest
import com.nuvio.app.features.assistant.connection.api.SignInOutcome
import com.nuvio.app.features.assistant.connection.api.SignOutOutcome
import com.nuvio.app.features.assistant.internal.AssistantSmallTalkPolicy
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.ConnectionUi
import com.nuvio.app.features.assistant.internal.chat.PanelScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantChatControllerTest {
    // ------------------------------------------------------------------ fakes

    private class FakeConnection : ChatGptConnection {
        var status: ConnectionStatus = ConnectionStatus.SignedIn("me@example.com", "app_x")
        var signInOutcome: SignInOutcome = SignInOutcome.SignedIn("me@example.com", newRegistration = true)
        val scripts = ArrayDeque<List<AssistantStreamEvent>>()
        val requests = mutableListOf<ResponsesRequest>()

        override suspend fun status() = status
        override suspend fun signIn() = signInOutcome
        override suspend fun signOut() = SignOutOutcome(revoked = true)
        override suspend fun listModels(): ConnectionResult<List<ChatGptModel>> = ConnectionResult.Err(ConnectionError.Network)
        override fun respond(request: ResponsesRequest): Flow<AssistantStreamEvent> {
            requests += request
            return flowOf(*scripts.removeFirst().toTypedArray())
        }
        override suspend fun handOver(transport: HandoverTransport) = HandoverOutcome.NotSignedIn
        override suspend fun acceptHandover(record: ChatGptHandoverRecord): ConnectionResult<Unit> = ConnectionResult.Ok(Unit)
    }

    private data class ToolCall(val tool: String, val argumentsJson: String, val confirm: String?)

    private class FakeTools : AssistantToolsPort {
        val calls = mutableListOf<ToolCall>()
        val answers = mutableMapOf<String, ArrayDeque<ToolsResult<ToolCallResponse>>>()

        fun answer(tool: String, vararg results: ToolsResult<ToolCallResponse>) {
            answers.getOrPut(tool) { ArrayDeque() }.addAll(results)
        }

        override suspend fun manifest(): ToolsResult<ToolManifest> = ToolsResult.Ok(
            ToolManifest(
                tools = listOf(PREVIEW, APPLY, LIST).map { AssistantFunctionTool(it, "", JsonObject(emptyMap()), false) },
                rules = "",
                kinds = mapOf(PREVIEW to ToolKind.PREVIEW, APPLY to ToolKind.APPLY, LIST to ToolKind.READ),
                version = "1",
            ),
        )

        override suspend fun call(tool: String, argumentsJson: String, confirm: String?): ToolsResult<ToolCallResponse> {
            calls += ToolCall(tool, argumentsJson, confirm)
            return answers[tool]?.removeFirstOrNull() ?: error("no scripted answer for $tool")
        }
    }

    private class FakeHistory : ChatHistoryStore {
        val byProfile = mutableMapOf<String, List<StoredChat>>()
        val loads = mutableListOf<String>()
        val deletedAll = mutableListOf<String>()
        override suspend fun load(profileId: String): Result<List<StoredChat>> {
            loads += profileId
            return Result.success(byProfile[profileId].orEmpty())
        }
        override suspend fun replaceAll(profileId: String, chats: List<StoredChat>): Result<Unit> {
            byProfile[profileId] = chats
            return Result.success(Unit)
        }
        override suspend fun delete(profileId: String, chatId: String): Result<Unit> {
            byProfile[profileId] = byProfile[profileId].orEmpty().filterNot { it.id == chatId }
            return Result.success(Unit)
        }
        override suspend fun deleteAll(profileId: String): Result<Unit> {
            deletedAll += profileId
            byProfile.remove(profileId)
            return Result.success(Unit)
        }
    }

    private class FakeHost : AssistantHostPort {
        val profile = MutableStateFlow<AssistantProfile?>(AssistantProfile("1", "Kai"))
        override val activeProfile: StateFlow<AssistantProfile?> = profile
        val refreshed = mutableListOf<String>()
        val opened = mutableListOf<String>()
        override fun refreshSurface(surface: String) { refreshed += surface }
        override fun openInBrowser(url: String) { opened += url }
    }

    private class Rig(scope: TestScope) {
        val connection = FakeConnection()
        val tools = FakeTools()
        val history = FakeHistory()
        val host = FakeHost()
        private var ids = 0
        val controller = AssistantChatController(
            connection = connection,
            tools = tools,
            history = history,
            host = host,
            scope = scope.backgroundScope,
            nowMs = { BASE_MS + scope.testScheduler.currentTime },
            hourOfDay = { 20 },
            newChatId = { "chat-${++ids}" },
        )
        val thread get() = controller.state.value.thread
        val lastReply get() = thread?.turns?.last()?.reply
    }

    private fun previewResponse(hash: String, token: String) = ToolsResult.Ok(
        ToolCallResponse(
            tool = PREVIEW, kind = ToolKind.PREVIEW, isError = false, modelOutput = """{"ok":true}""", output = null,
            errorCode = null, retryAfterSeconds = null,
            card = ToolCard.Preview(
                preview = JsonObject(mapOf("summary" to JsonPrimitive("1 collection created"))),
                apply = ApplyCall(APPLY, """{"preview_hash":"$hash"}""", token, BASE_MS + 10 * 60_000),
                destructive = false, stale = false, collections = emptyList(),
            ),
        ),
    )

    private val doneResponse = ToolsResult.Ok(
        ToolCallResponse(APPLY, ToolKind.APPLY, false, """{"ok":true}""", null, null, null, ToolCard.Done(JsonObject(emptyMap()))),
    )

    private fun callPreview() = listOf(
        AssistantStreamEvent.FunctionCall("call-1", PREVIEW, "tuvora", """{"name":"Rainy Sunday"}"""),
        AssistantStreamEvent.Completed(null),
    )

    private val textReply = listOf(AssistantStreamEvent.TextDelta(null, "Here it is.\n"), AssistantStreamEvent.Completed(null))

    /** Sends one message that previews a collection; returns the rig with a Live preview. */
    private fun TestScope.livePreview(): Rig {
        val rig = Rig(this)
        runCurrent()
        rig.connection.scripts += callPreview()
        rig.connection.scripts += textReply
        rig.tools.answer(PREVIEW, previewResponse("h1", "tok-1"))
        rig.controller.open()
        rig.controller.send("Make a rainy Sunday collection")
        runCurrent()
        return rig
    }

    // ------------------------------------------------------------------ tests

    @Test
    fun `a preview tool call settles a live preview card and never sends a confirm token`() = runTest {
        val rig = livePreview()
        val reply = assertIs<Reply.Preview>(rig.lastReply)
        assertEquals(PreviewStatus.LIVE, reply.status)
        assertEquals(listOf(ToolCall(PREVIEW, """{"name":"Rainy Sunday"}""", null)), rig.tools.calls)
        assertEquals(2, rig.connection.requests.size, "the tool output went back to the model once")
        assertTrue(rig.connection.requests.none { r -> r.input.any { "tok-1" in it.toString() } }, "the token never reaches the model")
    }

    @Test
    fun `apply sends the confirm token and pulls the touched surface`() = runTest {
        val rig = livePreview()
        rig.tools.answer(APPLY, doneResponse)
        val turnId = rig.thread!!.turns.last().id
        rig.controller.apply(turnId)
        runCurrent()
        assertEquals(ToolCall(APPLY, """{"preview_hash":"h1"}""", "tok-1"), rig.tools.calls.last())
        assertEquals(PreviewStatus.APPLIED, assertIs<Reply.Preview>(rig.lastReply).status)
        assertEquals(listOf("collections"), rig.host.refreshed)
    }

    @Test
    fun `a write the model asks for is refused and never reaches the server`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.connection.scripts += listOf(
            AssistantStreamEvent.FunctionCall("call-1", APPLY, "tuvora", """{"preview_hash":"h1"}"""),
            AssistantStreamEvent.Completed(null),
        )
        rig.connection.scripts += textReply
        rig.controller.open()
        rig.controller.send("Just save it")
        runCurrent()
        assertTrue(rig.tools.calls.isEmpty(), "no tool call reached the server")
        assertTrue(rig.connection.requests[1].input.any { "not_allowed" in it.toString() }, "the model was told no")
        assertIs<Reply.Answer>(rig.lastReply)
    }

    @Test
    fun `a refused confirm token shows the fresh preview and replaces the old one`() = runTest {
        val rig = livePreview()
        val first = rig.thread!!.turns.last().id
        rig.tools.answer(APPLY, ToolsResult.Err(ToolsError.ConfirmRefused("confirm_invalid")))
        rig.tools.answer(PREVIEW, previewResponse("h2", "tok-2"))
        rig.controller.apply(first)
        runCurrent()
        val turns = rig.thread!!.turns
        assertEquals(PreviewStatus.REPLACED, (turns.first { it.id == first }.reply as Reply.Preview).status)
        val fresh = assertIs<Reply.Preview>(turns.last().reply)
        assertEquals(PreviewStatus.LIVE, fresh.status)
        assertEquals("tok-2", fresh.card.apply?.confirm)
        assertTrue(rig.host.refreshed.isEmpty(), "nothing was saved")
    }

    @Test
    fun `small talk is answered on the device with no model request`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.controller.open()
        rig.controller.send("hi")
        runCurrent()
        assertTrue(rig.connection.requests.isEmpty())
        assertEquals(listOf<AnswerBlock>(AnswerBlock.Text("Hello. What can I help with?")), assertIs<Reply.Answer>(rig.lastReply).blocks)
        rig.controller.send("apply it")
        runCurrent()
        assertEquals(AssistantSmallTalkPolicy.NO_PREVIEW, (assertIs<Reply.Answer>(rig.lastReply).blocks.single() as AnswerBlock.Text).body)
    }

    @Test
    fun `chats are kept per profile and switching profile closes the chat`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.connection.scripts += textReply
        rig.controller.open()
        rig.controller.send("What should I watch tonight?")
        runCurrent()
        assertEquals(listOf("chat-1"), rig.history.byProfile["1"]?.map { it.id }, "saved under profile 1")
        rig.host.profile.value = AssistantProfile("2", "Sam")
        runCurrent()
        assertNull(rig.thread, "profile 1's chat is not shown to profile 2")
        assertEquals(listOf("1", "2"), rig.history.loads)
        assertNull(rig.history.byProfile["2"])
    }

    @Test
    fun `delete chats removes this profile's chats`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.connection.scripts += textReply
        rig.controller.open()
        rig.controller.send("What should I watch tonight?")
        runCurrent()
        rig.controller.askDeleteChats()
        assertEquals(PanelScreen.ConfirmDeleteChats, rig.controller.state.value.screen)
        rig.controller.confirmDeleteChats()
        runCurrent()
        assertEquals(listOf("1"), rig.history.deletedAll)
        assertNull(rig.thread)
    }

    @Test
    fun `connecting shows the plan notice then the signed in chat`() = runTest {
        val rig = Rig(this)
        rig.connection.status = ConnectionStatus.SignedOut
        runCurrent()
        assertEquals(ConnectionUi.SignedOut, rig.controller.state.value.connection)
        rig.controller.connect()
        runCurrent()
        assertEquals(ConnectionUi.PlanNotice("me@example.com"), rig.controller.state.value.connection)
        rig.controller.dismissPlanNotice()
        assertEquals(ConnectionUi.SignedIn("me@example.com"), rig.controller.state.value.connection)
    }

    @Test
    fun `a sign in without an eligible plan says so instead of retrying`() = runTest {
        val rig = Rig(this)
        rig.connection.status = ConnectionStatus.SignedOut
        rig.connection.signInOutcome = SignInOutcome.Failed(ConnectionError.NotEligible)
        runCurrent()
        rig.controller.connect()
        runCurrent()
        assertEquals(ConnectionUi.ConnectFailed(com.nuvio.app.features.assistant.internal.chat.ConnectFailure.NOT_ELIGIBLE), rig.controller.state.value.connection)
    }

    @Test
    fun `the usage limit ends the turn with E2 and marks the plan line`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.connection.scripts += listOf(AssistantStreamEvent.Failed(ConnectionError.UsageLimitReached))
        rig.controller.open()
        rig.controller.send("What should I watch tonight?")
        runCurrent()
        assertEquals(FailureCopy.E2_USAGE_LIMIT, assertIs<Reply.Failed>(rig.lastReply).failure.copy)
        assertTrue(rig.controller.state.value.limitReached)
    }

    @Test
    fun `sources open in the system browser and only over https`() = runTest {
        val rig = Rig(this)
        rig.controller.openSource("https://example.com/a")
        rig.controller.openSource("javascript:alert(1)")
        assertEquals(listOf("https://example.com/a"), rig.host.opened)
    }

    private companion object {
        const val BASE_MS = 1_800_000_000_000L
        const val PREVIEW = "tuvora_preview_collection_changes"
        const val APPLY = "tuvora_apply_collection_changes"
        const val LIST = "tuvora_list_collections"
    }
}
