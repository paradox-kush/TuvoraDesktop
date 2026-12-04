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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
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
    val lastIndex = turns.lastIndex + if (thread?.earlierTurnsRemoved == true) 1 else 0
    val atBottom by remember { derivedStateOf { !list.canScrollForward } }
    var newBelow by remember { mutableStateOf(false) }
    val signature = turns.size to turns.last().reply.let { it::class to (it as? Reply.Answer)?.blocks?.size }
    LaunchedEffect(signature) {
        if (atBottom || turns.last().reply is Reply.Working) {
            list.animateScrollToItem(lastIndex)
            newBelow = false
        } else {
            newBelow = true
        }
    }
    LaunchedEffect(atBottom) { if (atBottom) newBelow = false }

    Box(Modifier.fillMaxSize()) {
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
        }
        if (newBelow) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).clip(PillShape)
                    .background(MaterialTheme.nuvio.colors.surfaceElevated)
                    .clickable { newBelow = false }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.nuvio.colors.textPrimary, modifier = Modifier.size(16.dp))
                Text(AssistantCopy.NEW_REPLY_BELOW, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.nuvio.colors.textPrimary)
            }
        }
    }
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
            is Reply.Working -> WorkingLine(state.statusLine)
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
                .clip(BubbleShape)
                .background(c.surfaceCard)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun WorkingLine(line: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NuvioLoadingIndicator(size = 18.dp)
        Text(line ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary)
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
                QuietButton(AssistantCopy.TRY_AGAIN, onClick = { controller.tryAgain(turnId) })
            }
            is AnswerPhase.Streaming -> WorkingLine(state.statusLine)
            AnswerPhase.Complete -> Unit
        }
        if (chips.isNotEmpty()) ChipRow(chips, onChip = controller::chip)
    }
}
