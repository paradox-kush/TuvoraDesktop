package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.api.AnswerBlock
import com.nuvio.app.features.assistant.api.AnswerPhase
import com.nuvio.app.features.assistant.api.Reply
import com.nuvio.app.features.assistant.api.StopReason
import com.nuvio.app.features.assistant.api.Turn
import com.nuvio.app.features.assistant.internal.AssistantGreetingPolicy
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.AssistantPanelState

/**
 * The thread (PATTERN §2.2, §3.0): the user's messages as right-aligned bubbles, replies as text and full-width cards,
 * newest at the bottom. Scrolls to a new reply unless the reader has scrolled up — then "New reply below" instead.
 */
@Composable
internal fun ThreadView(state: AssistantPanelState, controller: AssistantChatController) {
    val thread = state.thread
    val turns = thread?.turns.orEmpty()
    if (turns.isEmpty()) {
        EmptyChat(state, controller)
        return
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The last item is an empty end marker: scrolling to it can only land at the very bottom, so the newest card is
    // shown whole (scrolling to the last TURN aligned its top and left a tall card's foot under the composer).
    val endIndex = turns.size + if (thread?.earlierTurnsRemoved == true) 1 else 0
    val atBottom by remember { derivedStateOf { !list.canScrollForward } }
    var newBelow by remember { mutableStateOf(false) }
    val last = turns.last()
    val signature = listOf(
        turns.size, last.reply::class, (last.reply as? Reply.Answer)?.blocks?.size, (last.reply as? Reply.Preview)?.status,
        last.chips.size, state.steps.size,
    )
    LaunchedEffect(signature) {
        if (ThreadScrollPolicy.followNewContent(atBottom, last.reply is Reply.Working, newMessage = last.reply is Reply.Working && last.message != null)) {
            list.animateScrollToItem(endIndex)
            newBelow = false
        } else {
            newBelow = true
        }
    }
    LaunchedEffect(atBottom) { if (atBottom) newBelow = false }

    ThreadWithNewReplyLine(
        showLine = newBelow,
        thread = {
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 8.dp),
            ) {
                if (thread?.earlierTurnsRemoved == true) {
                    item(key = "trimmed") { QuietLine(AssistantCopy.TRIMMED) }
                }
                items(turns, key = { it.id }) { turn ->
                    TurnView(turn, newest = turn.id == turns.last().id, state = state, controller = controller)
                }
                item(key = END_KEY) { Spacer(Modifier.size(1.dp)) }
            }
        },
        line = {
            // "New reply below" scrolls to it (live check gap 5: it only hid itself). Upstream's chip (C5).
            ChipPill(
                AssistantCopy.NEW_REPLY_BELOW,
                onClick = {
                    newBelow = false
                    scope.launch { list.animateScrollToItem(endIndex) }
                },
            )
        },
    )
}

private const val END_KEY = "end"

/**
 * The thread, with the "New reply below" line on its own row under it, just above the composer (PATTERN §2). Never an
 * overlay: floating over the thread it covered the newest card's buttons (live check 12-06b). Tested.
 */
@Composable
internal fun ThreadWithNewReplyLine(showLine: Boolean, thread: @Composable () -> Unit, line: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { thread() }
        if (showLine) {
            Box(Modifier.fillMaxWidth().padding(top = NuvioTokens.Space.s6), contentAlignment = Alignment.Center) { line() }
        }
    }
}

/** When the thread follows new content by itself. Pure (tested): never yank a reader who scrolled up. */
internal object ThreadScrollPolicy {
    /** At the bottom already, or the person just sent a message (their own message always brings them down). */
    fun followNewContent(atBottom: Boolean, working: Boolean, newMessage: Boolean): Boolean = atBottom || (working && newMessage)
}

@Composable
private fun EmptyChat(state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
        Text(state.greeting.ifEmpty { AssistantGreetingPolicy.greeting(20) }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.textPrimary)
        Spacer(Modifier.size(4.dp))
        Text(AssistantGreetingPolicy.SUBLINE, style = MaterialTheme.typography.bodyMedium, color = c.textMuted)
        Spacer(Modifier.size(16.dp))
        ChipRow(AssistantGreetingPolicy.chips, onChip = controller::chip)
        Spacer(Modifier.size(4.dp))
    }
}

@Composable
private fun TurnView(turn: Turn, newest: Boolean, state: AssistantPanelState, controller: AssistantChatController) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        turn.message?.let { UserBubble(it) }
        when (val reply = turn.reply) {
            is Reply.Working -> WorkingLine(state.statusLine, state.steps)
            is Reply.Answer -> AnswerView(turn.id, reply, state, controller)
            is Reply.Preview -> PreviewView(turn, reply, newest, state, controller)
            is Reply.Question -> QuestionCard(reply, controller)
            Reply.NothingToDo -> PlainReply(AssistantCopy.NOTHING_TO_DO)
            is Reply.NoMatches -> ThreadCard {
                Text(AssistantCopy.NO_MATCHES_TITLE, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.nuvio.colors.textPrimary)
                Text(AssistantCopy.noMatchesBody(reply.criteria), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary)
            }
            is Reply.Failed -> FailureCard(turn.id, reply.failure, newest, controller)
            is Reply.Stopped -> {
                QuietLine(if (reply.reason == StopReason.USER) AssistantCopy.STOPPED else AssistantCopy.STOPPED_LEFT)
                if (newest) ChipRow(listOf(AssistantCopy.ASK_AGAIN), onChip = { controller.askAgain(turn.id) })
            }
        }
        if (newest && turn.chips.isNotEmpty() && !turn.reply.isRunning) ChipRow(turn.chips, onChip = controller::chip)
    }
}

@Composable
private fun UserBubble(text: String) {
    val c = MaterialTheme.nuvio.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = c.textPrimary,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(MaterialTheme.nuvio.shapes.compactCard)
                .background(c.surfaceCard)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}

/** The step running now, and under it the steps already done this turn (fixed phrases, no user data). */
@Composable
private fun WorkingLine(line: String?, steps: List<String> = emptyList()) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NuvioLoadingIndicator(size = 18.dp)
            Text(line ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary)
        }
        if (steps.isNotEmpty()) {
            Text(
                steps.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.nuvio.colors.textMuted,
                modifier = Modifier.padding(start = 28.dp),
            )
        }
    }
}

@Composable
internal fun PlainReply(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.nuvio.colors.textPrimary)
}

@Composable
internal fun QuietLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textMuted)
}

/** Answer = Text blocks as plain replies (no marker, §3.0) and the other blocks on one read-only card. */
@Composable
private fun AnswerView(turnId: String, reply: Reply.Answer, state: AssistantPanelState, controller: AssistantChatController) {
    val texts = reply.blocks.filterIsInstance<AnswerBlock.Text>()
    val chips = reply.blocks.filterIsInstance<AnswerBlock.Chips>().flatMap { it.requests }
    val cardBlocks = reply.blocks.filterNot { it is AnswerBlock.Text || it is AnswerBlock.Chips }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Text keeps its place relative to the card: leading texts above, trailing ones below.
        val firstCard = reply.blocks.indexOfFirst { it !is AnswerBlock.Text && it !is AnswerBlock.Chips }
        val leading = if (firstCard < 0) texts else reply.blocks.take(firstCard).filterIsInstance<AnswerBlock.Text>()
        val trailing = texts - leading.toSet()
        leading.forEach { PlainReply(it.body) }
        if (cardBlocks.isNotEmpty()) {
            ThreadCard { cardBlocks.forEach { AnswerBlockView(turnId, it, state, controller) } }
        }
        trailing.forEach { PlainReply(it.body) }
        when (reply.phase) {
            is AnswerPhase.Cut -> {
                QuietLine(AssistantCopy.CUT)
                QuietButton(AssistantCopy.RETRY, onClick = { controller.tryAgain(turnId) })
            }
            is AnswerPhase.Streaming -> WorkingLine(state.statusLine, state.steps)
            AnswerPhase.Complete -> Unit
        }
        if (chips.isNotEmpty()) ChipRow(chips, onChip = controller::chip)
    }
}
