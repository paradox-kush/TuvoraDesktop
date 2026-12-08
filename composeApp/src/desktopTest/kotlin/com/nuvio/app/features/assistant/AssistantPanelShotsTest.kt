package com.nuvio.app.features.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.api.ApplyCall
import com.nuvio.app.features.assistant.api.AssistantHostPort
import com.nuvio.app.features.assistant.api.AssistantProfile
import com.nuvio.app.features.assistant.api.AssistantToolsPort
import com.nuvio.app.features.assistant.api.ChatHistoryStore
import com.nuvio.app.features.assistant.api.CollectionPreview
import com.nuvio.app.features.assistant.api.CollectionTabPreview
import com.nuvio.app.features.assistant.api.StoredChat
import com.nuvio.app.features.assistant.api.StoredTurn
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
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.ui.AssistantPanelHostImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Renders each side-panel state offscreen to PNG with fake ChatGPT + tools (no real sign-in, no network).
 * Runs only with `TUVORA_ASSISTANT_SHOTS=<dir>`; otherwise it does nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantPanelShotsTest {
    private val outDir: File? = System.getenv("TUVORA_ASSISTANT_SHOTS")?.let(::File)

    private class Conn : ChatGptConnection {
        var status: ConnectionStatus = ConnectionStatus.SignedIn("kai@example.com", "app_x")
        var signIn: suspend () -> SignInOutcome = { SignInOutcome.SignedIn("kai@example.com", true) }
        val scripts = ArrayDeque<List<AssistantStreamEvent>?>()
        override suspend fun status() = status
        override suspend fun signIn() = signIn.invoke()
        override suspend fun signOut() = SignOutOutcome(true)
        override suspend fun listModels(): ConnectionResult<List<ChatGptModel>> = ConnectionResult.Err(ConnectionError.Network)
        override fun respond(request: ResponsesRequest): Flow<AssistantStreamEvent> {
            val next = scripts.removeFirstOrNull() ?: return flow { awaitCancellation() }
            return flowOf(*next.toTypedArray())
        }
        override suspend fun handOver(transport: HandoverTransport) = HandoverOutcome.NotSignedIn
        override suspend fun acceptHandover(record: ChatGptHandoverRecord): ConnectionResult<Unit> = ConnectionResult.Ok(Unit)
    }

    private class Tools : AssistantToolsPort {
        val answers = mutableMapOf<String, ArrayDeque<ToolsResult<ToolCallResponse>>>()
        fun answer(tool: String, vararg r: ToolsResult<ToolCallResponse>) { answers.getOrPut(tool) { ArrayDeque() }.addAll(r) }
        override suspend fun manifest(): ToolsResult<ToolManifest> = ToolsResult.Ok(
            ToolManifest(
                tools = listOf(PREVIEW, APPLY, DEL_PREVIEW, DELETE).map { AssistantFunctionTool(it, "", JsonObject(emptyMap()), false) },
                rules = "",
                kinds = mapOf(PREVIEW to ToolKind.PREVIEW, APPLY to ToolKind.APPLY, DEL_PREVIEW to ToolKind.PREVIEW, DELETE to ToolKind.APPLY),
                version = "1",
            ),
        )
        override suspend fun call(tool: String, argumentsJson: String, confirm: String?) =
            answers[tool]?.removeFirstOrNull() ?: ToolsResult.Err(ToolsError.Unavailable(503))
    }

    private class History(val chats: List<StoredChat> = emptyList()) : ChatHistoryStore {
        override suspend fun load(profileId: String) = Result.success(chats)
        override suspend fun replaceAll(profileId: String, chats: List<StoredChat>) = Result.success(Unit)
        override suspend fun delete(profileId: String, chatId: String) = Result.success(Unit)
        override suspend fun deleteAll(profileId: String) = Result.success(Unit)
    }

    private class Host : AssistantHostPort {
        override val activeProfile: StateFlow<AssistantProfile?> = MutableStateFlow(AssistantProfile("1", "Kai"))
        override fun refreshSurface(surface: String) = Unit
        override fun openInBrowser(url: String) = Unit
    }

    private class Rig(history: History = History()) {
        val scope = TestScope(StandardTestDispatcher())
        val conn = Conn()
        val tools = Tools()
        var ids = 0
        val controller = AssistantChatController(
            conn, tools, history, Host(), scope.backgroundScope,
            nowMs = { NOW + scope.testScheduler.currentTime }, hourOfDay = { 20 }, newChatId = { "c${++ids}" },
        )
        fun settle() = scope.testScheduler.runCurrent()
        fun lastTurnId() = controller.state.value.thread!!.turns.last().id
    }

    private fun collectionPreview(hash: String, token: String, tabs: Int = 4) = ToolsResult.Ok(
        ToolCallResponse(
            PREVIEW, ToolKind.PREVIEW, false, """{"ok":true}""", null, null, null,
            ToolCard.Preview(
                preview = JsonObject(mapOf(
                    "summary" to JsonObject(mapOf("collections_created" to JsonPrimitive(1), "tabs_added" to JsonPrimitive(tabs))),
                    "warnings" to JsonArray(listOf(JsonPrimitive("Two tabs get their cover when you apply."))),
                )),
                apply = ApplyCall(APPLY, """{"preview_hash":"$hash"}""", token, NOW + 600_000),
                destructive = false, stale = false,
                collections = listOf(CollectionPreview("col1", "Rainy Sunday", true, listOf(
                    CollectionTabPreview("t1", "Slow-burn noir", null, "🌧", false),
                    CollectionTabPreview("t2", "Cosy mysteries", null, "🕯", false),
                    CollectionTabPreview("t3", "Comfort rewatches", null, "☕", true),
                    CollectionTabPreview("t4", "Under 90 minutes", null, "⏱", true),
                ).take(tabs))),
            ),
        ),
    )

    private fun previewTurn(rig: Rig, message: String = "Make a rainy Sunday collection") {
        rig.conn.scripts += listOf(AssistantStreamEvent.FunctionCall("k1", PREVIEW, "tuvora", """{"name":"Rainy Sunday"}"""), AssistantStreamEvent.Completed(null))
        rig.conn.scripts += listOf(AssistantStreamEvent.TextDelta(null, "Here's the preview.\n"), AssistantStreamEvent.Completed(null))
        rig.tools.answer(PREVIEW, collectionPreview("h1", "tok1"))
        rig.controller.open(); rig.settle()
        rig.controller.send(message); rig.settle()
    }

    private val done = ToolsResult.Ok(ToolCallResponse(APPLY, ToolKind.APPLY, false, "{}", null, null, null, ToolCard.Done(JsonObject(emptyMap()))))

    @Composable
    private fun FakeApp() {
        val c = MaterialTheme.nuvio.colors
        Column(Modifier.fillMaxSize().background(c.background).padding(32.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Home", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = c.textPrimary)
            repeat(3) { row ->
                Text(listOf("Continue watching", "Rainy Sunday", "Trending").getOrElse(row) { "" }, style = MaterialTheme.typography.titleMedium, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(7) { i ->
                        Box(Modifier.size(width = 120.dp, height = 176.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E2A2A + 0x0A0A0A * ((i + row) % 3))))
                    }
                }
            }
        }
    }

    private fun shot(name: String, rig: Rig, widthDp: Int = 1280, heightDp: Int = 800) {
        val dir = outDir ?: return
        dir.mkdirs()
        rig.settle()
        val host = AssistantPanelHostImpl(rig.controller)
        val scale = 2f
        val scene = ImageComposeScene((widthDp * scale).toInt(), (heightDp * scale).toInt(), Density(scale)) {
            NuvioTheme(darkTheme = true) { host.Frame(onOpenTitle = { _, _, _ -> }, onOpenSignIn = {}) { FakeApp() } }
        }
        try {
            var t = 0L
            repeat(8) { scene.render(t); t += 100_000_000L }
            val image = scene.render(t)
            File(dir, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `render every panel state`() {
        if (outDir == null) return

        Rig().apply { conn.status = ConnectionStatus.SignedOut; settle(); controller.open(); shot("01-connect", this) }
        Rig().apply {
            conn.status = ConnectionStatus.SignedOut
            val never = CompletableDeferred<SignInOutcome>()
            conn.signIn = { never.await() }
            settle(); controller.open(); controller.connect(); shot("02-connecting", this)
        }
        Rig().apply { conn.status = ConnectionStatus.SignedOut; settle(); controller.open(); controller.connect(); shot("03-plan-notice", this) }
        Rig().apply {
            conn.status = ConnectionStatus.SignedOut; conn.signIn = { SignInOutcome.Failed(ConnectionError.NotEligible) }
            settle(); controller.open(); controller.connect(); shot("04-connect-not-eligible-E1", this)
        }
        Rig().apply { settle(); controller.open(); shot("05-empty-chat", this) }
        Rig().apply { settle(); controller.open(); controller.send("What should I watch tonight?"); shot("06-working", this) }
        Rig().apply {
            conn.scripts += listOf(
                AssistantStreamEvent.TextDelta(null, "root = Answer([intro, more])\n"),
                AssistantStreamEvent.TextDelta(null, "intro = Text(\"You've got three hours. A long noir, or two quick comfort rewatches?\")\n"),
                AssistantStreamEvent.TextDelta(null, "more = Chips([\"Something under 2 hours\", \"Make it a collection\"])\n"),
                AssistantStreamEvent.Completed(null),
            )
            settle(); controller.open(); controller.send("What should I watch tonight?"); shot("07-answer", this)
        }
        Rig().apply { settle(); previewTurn(this); shot("08-live-preview", this) }
        Rig().apply {
            settle(); previewTurn(this)
            tools.answer(APPLY, ToolsResult.Err(ToolsError.ConfirmRefused("confirm_invalid")))
            tools.answer(PREVIEW, collectionPreview("h2", "tok2", tabs = 3))
            controller.apply(lastTurnId()); shot("09-replaced-stale-A1", this)
        }
        Rig().apply { settle(); previewTurn(this); tools.answer(APPLY, done); controller.apply(lastTurnId()); shot("10-applied-done", this) }
        Rig().apply {
            conn.scripts += listOf(AssistantStreamEvent.Failed(ConnectionError.UsageLimitReached))
            settle(); controller.open(); controller.send("What should I watch tonight?"); shot("11-usage-limit-E2", this)
        }
        Rig().apply {
            tools.answer(PREVIEW, ToolsResult.Err(ToolsError.NotSignedInToTuvora))
            conn.scripts += listOf(AssistantStreamEvent.FunctionCall("k1", PREVIEW, "tuvora", "{}"), AssistantStreamEvent.Completed(null))
            settle(); controller.open(); controller.send("Make a rainy Sunday collection"); shot("12-tuvora-signed-out-T2", this)
        }
        Rig().apply {
            conn.scripts += listOf(AssistantStreamEvent.FunctionCall("k1", DEL_PREVIEW, "tuvora", """{"id":"p1"}"""), AssistantStreamEvent.Completed(null))
            conn.scripts += listOf(AssistantStreamEvent.Completed(null))
            tools.answer(DEL_PREVIEW, ToolsResult.Ok(ToolCallResponse(
                DEL_PREVIEW, ToolKind.PREVIEW, false, "{}", null, null, null,
                ToolCard.Preview(
                    JsonObject(mapOf("summary" to JsonPrimitive("Deletes the playlist \"Old IPTV\" and its 1,204 channels."))),
                    ApplyCall(DELETE, """{"preview_hash":"d1"}""", "tokd", NOW + 600_000), destructive = true, stale = false, collections = emptyList(),
                ),
            )))
            settle(); controller.open(); controller.send("Delete my Old IPTV playlist"); shot("13-destructive-preview", this)
        }
        val past = (1..4).map { i ->
            StoredChat("old$i", "1", listOf("Rainy Sunday collection", "Tidy my Home rows", "What's on tonight", "Hide the shopping channels")[i - 1],
                NOW - i * 86_400_000L, NOW - i * 86_400_000L, NOW - i * 86_400_000L, listOf(StoredTurn("hi", "Hello.", null)))
        }
        Rig(History(past)).apply { settle(); controller.open(); controller.showRecentChats(); shot("14-recent-chats", this) }
        Rig(History(past)).apply { settle(); controller.open(); controller.showRecentChats(); controller.askDeleteChats(); shot("15-delete-chats-confirm", this) }
        Rig().apply { settle(); previewTurn(this); controller.toggleFullWidth(); shot("16-full-width", this) }
        Rig().apply { settle(); previewTurn(this); shot("17-overlay-under-900dp", this, widthDp = 860, heightDp = 720) }
        Rig().apply { settle(); previewTurn(this); controller.close(); shot("18-closed", this) }
    }

    private companion object {
        const val NOW = 1_796_400_000_000L
        const val PREVIEW = "tuvora_preview_collection_changes"
        const val APPLY = "tuvora_apply_collection_changes"
        const val DEL_PREVIEW = "tuvora_preview_playlist_delete"
        const val DELETE = "tuvora_delete_playlist"
    }
}
