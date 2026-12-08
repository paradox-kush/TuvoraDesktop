package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import com.nuvio.app.features.assistant.internal.chat.PickTargets
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.assistant.api.AnswerBlock
import com.nuvio.app.features.assistant.api.AssistantFailure
import com.nuvio.app.features.assistant.api.CollectionTabPreview
import com.nuvio.app.features.assistant.api.PreviewNotice
import com.nuvio.app.features.assistant.api.PreviewStatus
import com.nuvio.app.features.assistant.api.Reply
import com.nuvio.app.features.assistant.api.RetryRule
import com.nuvio.app.features.assistant.api.TableCell
import com.nuvio.app.features.assistant.api.ToolValue
import com.nuvio.app.features.assistant.api.Turn
import com.nuvio.app.features.assistant.internal.PreviewCardPolicy
import com.nuvio.app.features.assistant.internal.chat.AssistantChatController
import com.nuvio.app.features.assistant.internal.chat.AssistantPanelState
import com.nuvio.app.features.assistant.internal.history.ToolValues

// ------------------------------------------------------------------ answer blocks (§3.3 registry v1)

/** Opens a pick's details page; provided by the panel frame, which owns the shell's navigation callback. */
internal val LocalOpenPick = staticCompositionLocalOf<(String) -> Unit> { {} }

/** One settled, validated block. Labels and formatting are the device's (D32), never the model's. */
@Composable
internal fun AnswerBlockView(turnId: String, block: AnswerBlock, state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    when (block) {
        is AnswerBlock.Text -> PlainReply(block.body)
        is AnswerBlock.Posters -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            block.name?.let { SectionTitle(it) }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                block.ids.forEach { id ->
                    val art = state.titles[id]
                    // Opens the title's details page; a pick with no known page stays a plain picture.
                    val opens = PickTargets.of(id, art) != null
                    val openPick = LocalOpenPick.current
                    PosterTile(
                        art?.name ?: "", art?.posterUrl, seed = id,
                        modifier = Modifier.width(92.dp).then(
                            if (opens) {
                                Modifier.clip(MaterialTheme.nuvio.shapes.poster)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(onClickLabel = AssistantCopy.openTitle(art?.name.orEmpty())) { openPick(id) }
                            } else Modifier,
                        ),
                    )
                }
            }
        }
        is AnswerBlock.Stats -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            block.items.forEach { stat ->
                Column(
                    Modifier.weight(1f).clip(MaterialTheme.nuvio.shapes.compactCard).background(c.surfaceCard).padding(NuvioTokens.Space.s10),
                ) {
                    Text(ToolValues.display(stat.fact.value), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.textPrimary)
                    Text(factLabel(stat.fact.ref), style = MaterialTheme.typography.labelMedium, color = c.textSecondary, maxLines = 2)
                    stat.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.textMuted, maxLines = 2) }
                }
            }
        }
        is AnswerBlock.ListFromTool -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            block.title?.let { SectionTitle(it) }
            block.rows.forEach { row ->
                val fields = (row as? ToolValue.Obj)?.fields.orEmpty()
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(fields[block.show]?.let(ToolValues::display).orEmpty(), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    block.detail?.let { d -> fields[d]?.let { Text(ToolValues.display(it), style = MaterialTheme.typography.labelMedium, color = c.textMuted) } }
                }
            }
            if (block.moreCount > 0) Text("and ${block.moreCount} more", style = MaterialTheme.typography.labelMedium, color = c.textMuted)
        }
        is AnswerBlock.ListOfWords -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.title?.let { SectionTitle(it) }
            block.items.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, color = c.textPrimary) }
            Marker()
        }
        is AnswerBlock.Table -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth()) {
                block.columns.forEach { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = c.textSecondary, modifier = Modifier.weight(1f)) }
            }
            block.rows.forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    row.forEach { cell ->
                        val text = when (cell) {
                            is TableCell.Fact -> ToolValues.display(cell.fact.value)
                            is TableCell.Words -> cell.text
                        }
                        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 2)
                    }
                }
            }
            if (block.hasModelWords) Marker()
        }
        is AnswerBlock.Guide -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Channel, programme and times all come from the stored guide (guide_lookup); the model wrote only ids.
            block.slots.mapNotNull { state.programmes[it] }.forEach { slot ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${slot.start}–${slot.end}", style = MaterialTheme.typography.labelMedium, color = c.textMuted, modifier = Modifier.width(84.dp))
                    Column(Modifier.weight(1f)) {
                        Text(slot.title, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(slot.channel, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (slot.now) Text(AssistantCopy.NOW, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = c.accent)
                }
            }
        }
        is AnswerBlock.Progress -> {
            val p = state.progressOf[block.titleId]
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PosterTile(p?.name.orEmpty(), p?.posterUrl, seed = block.titleId, modifier = Modifier.width(56.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(p?.name ?: block.titleId, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    p?.let { AssistantCopy.progressLine(it) }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                    if (p != null) {
                        Box(Modifier.fillMaxWidth().height(NuvioTokens.Space.s4).clip(MaterialTheme.nuvio.shapes.chip).background(c.surfaceElevated)) {
                            Box(Modifier.fillMaxWidth(p.percent / 100f).height(4.dp).background(c.accent))
                        }
                        p.episodesLeft?.let { Text(AssistantCopy.episodesLeft(it), style = MaterialTheme.typography.labelSmall, color = c.textMuted) }
                    }
                }
            }
        }
        AnswerBlock.Sources -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val sources = state.sources[turnId].orEmpty()
            if (sources.isNotEmpty()) {
                Text("Sources", style = MaterialTheme.typography.labelMedium, color = c.textMuted)
                sources.forEach { s -> LinkText(s.title, onClick = { controller.openSource(s.url) }) }
            }
        }
        is AnswerBlock.Chips -> Unit // drawn under the reply (D43)
        is AnswerBlock.SaveAsCollection -> QuietButton(
            AssistantCopy.SAVE_AS_COLLECTION,
            onClick = { controller.send(block.name?.let { "Save these as a collection called $it" } ?: "Save these as a collection") },
        )
    }
}

/** `r2.episodes_left` → "Episodes left": the label is the device's, from the fact's own key. */
internal fun factLabel(ref: String): String {
    val key = ref.split('.').lastOrNull { it.toIntOrNull() == null && !(it.length <= 3 && it.startsWith("r") && it.drop(1).toIntOrNull() != null) } ?: ref
    return key.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.nuvio.colors.textPrimary)
}

@Composable
private fun Marker() {
    Text(AssistantCopy.IN_ASSISTANTS_WORDS, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.nuvio.colors.textMuted)
}

/** A cover tile: the real image when it resolves, else the title on the card surface (never a fake cover). */
@Composable
internal fun PosterTile(
    title: String,
    imageUrl: String?,
    @Suppress("UNUSED_PARAMETER") seed: String,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
) {
    val c = MaterialTheme.nuvio.colors
    Box(
        modifier
            .aspectRatio(if (wide) 16f / 9f else 2f / 3f)
            .clip(MaterialTheme.nuvio.shapes.poster)
            .background(c.surfaceCard),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (imageUrl != null) {
            NuvioAsyncImage(model = imageUrl, contentDescription = title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (imageUrl == null && title.isNotEmpty()) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                modifier = Modifier.padding(8.dp).padding(bottom = 4.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ preview (§3.0.1) and the Done line (D44)

@Composable
internal fun PreviewView(turn: Turn, reply: Reply.Preview, newest: Boolean, state: AssistantPanelState, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    val card = reply.card
    val extras = state.previews[turn.id]
    when (reply.status) {
        PreviewStatus.REPLACED -> SmallCard(card.caption, card.summary) { StatusWord(Icons.Rounded.SwapHoriz, AssistantCopy.REPLACED, AssistantCopy.REPLACED_LINE) }
        PreviewStatus.KEPT -> SmallCard(card.caption, null) { StatusWord(Icons.Rounded.Check, AssistantCopy.KEPT, AssistantCopy.KEPT_LINE) }
        PreviewStatus.EXPIRED -> {
            SmallCard(card.caption, card.summary) { StatusWord(Icons.Rounded.History, AssistantCopy.EXPIRED, null) }
            QuietLine(AssistantCopy.EXPIRED_LINE)
            if (newest && turn.message != null) ChipRow(listOf(AssistantCopy.ASK_AGAIN), onChip = { controller.askAgain(turn.id) })
        }
        PreviewStatus.APPLIED, PreviewStatus.UNDOING, PreviewStatus.UNDONE -> {
            SmallCard(card.caption, card.summary) {
                if (reply.status == PreviewStatus.UNDONE) StatusWord(Icons.Rounded.Undo, AssistantCopy.UNDONE, null)
                else StatusWord(Icons.Rounded.CheckCircle, AssistantCopy.APPLIED, null, tint = c.success)
            }
            DoneLine(turn, reply, state.previews[turn.id], controller)
        }
        PreviewStatus.LIVE, PreviewStatus.APPLYING, PreviewStatus.APPLY_FAILED -> {
            if (reply.notice == PreviewNotice.REFRESHED_AFTER_STALE) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(AssistantCopy.STALE_TITLE, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    Text(AssistantCopy.STALE_BODY, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
            LivePreviewCard(turn, reply, extras, state, controller)
            reply.failure?.let { FailureCard(turn.id, it, newest = false, controller = controller, compact = true) }
        }
    }
}

@Composable
private fun LivePreviewCard(
    turn: Turn,
    reply: Reply.Preview,
    extras: com.nuvio.app.features.assistant.internal.chat.PreviewExtras?,
    state: AssistantPanelState,
    controller: AssistantChatController,
) {
    val c = MaterialTheme.nuvio.colors
    val card = reply.card
    val applying = reply.status == PreviewStatus.APPLYING
    val busy = state.thread?.workingTurn != null || (state.thread?.applyingTurn != null && !applying)
    ThreadCard {
        Text(card.caption, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.textPrimary)
        if (card.summary.isNotEmpty()) Text(card.summary, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        // The real rendering: the collection's tabs as cover tiles (S1).
        extras?.collections?.firstOrNull()?.let { collection ->
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                collection.tabs.forEach { tab -> TabTile(tab) }
            }
            if (collection.isNew) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = c.accent, modifier = Modifier.size(14.dp))
                    Text("New", style = MaterialTheme.typography.labelMedium, color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        extras?.details?.forEach { warning ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = c.warning, modifier = Modifier.size(16.dp))
                Text(warning, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
        Spacer(Modifier.size(2.dp))
        if (reply.status == PreviewStatus.APPLY_FAILED) {
            // The reducer applies only a Live card: a fresh preview is one message away.
            QuietButton(AssistantCopy.RETRY, onClick = { controller.askAgain(turn.id) }, modifier = Modifier.fillMaxWidth(), enabled = turn.message != null && !busy)
        } else if (card.destructive) {
            DestructiveConfirm(applying = applying, enabled = !busy, onApply = { controller.apply(turn.id) }, onKeep = { controller.keep(turn.id) })
        } else if (applying) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                NuvioLoadingIndicator(size = 20.dp)
                Spacer(Modifier.size(10.dp))
                Text(AssistantCopy.APPLYING, style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
            }
        } else {
            NuvioPrimaryButton(AssistantCopy.APPLY, enabled = !busy && card.apply != null, onClick = { controller.apply(turn.id) })
            Text(AssistantCopy.FOOTNOTE, style = MaterialTheme.typography.labelMedium, color = c.textMuted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TabTile(tab: CollectionTabPreview) {
    Column(Modifier.width(104.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val image = tab.coverImageUrl?.takeUnless { tab.coverRendersOnApply }
        PosterTile(if (image == null) tab.title else "", image, seed = tab.id + tab.title, modifier = Modifier.fillMaxWidth(), wide = true)
        if (image != null) Text(tab.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.nuvio.colors.textPrimary, maxLines = 1)
    }
}

/**
 * A delete (DR-48): a plain destructive confirm on the card itself — "Keep it" first, then Delete in the destructive
 * button (B5). No typed word and no hold; DR-33's typed word stays on Detach and Remove playlist only. Undo follows
 * on the Done line when the server offers it.
 */
@Composable
private fun DestructiveConfirm(applying: Boolean, enabled: Boolean, onApply: () -> Unit, onKeep: () -> Unit) {
    Text(AssistantCopy.DESTRUCTIVE_FOOTNOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textSecondary)
    DialogButtons {
        DialogButton(text = AssistantCopy.KEEP_IT, onClick = onKeep, enabled = !applying)
        DialogButton(
            text = AssistantCopy.DELETE,
            onClick = onApply,
            style = DialogButtonStyle.Destructive,
            enabled = enabled,
            loading = applying,
        )
    }
}

@Composable
private fun SmallCard(caption: String, summary: String?, status: @Composable () -> Unit) {
    val c = MaterialTheme.nuvio.colors
    ThreadCard(quiet = true) {
        Text(caption, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        summary?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.textMuted) }
        status()
    }
}

/** "Done. It's on all your devices." + Undo while it is offered, else where to change it by hand (D44). */
@Composable
private fun DoneLine(turn: Turn, reply: Reply.Preview, extras: com.nuvio.app.features.assistant.internal.chat.PreviewExtras?, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    // Undo shows until its time is up (D44): one wait to the deadline, no ticking clock.
    var undoOpen by remember(reply.undoUntilMs) { mutableStateOf(reply.undoUntilMs != null) }
    LaunchedEffect(reply.undoUntilMs) {
        val until = reply.undoUntilMs ?: return@LaunchedEffect
        val left = until - kotlin.time.Clock.System.now().toEpochMilliseconds()
        if (left > 0) kotlinx.coroutines.delay(left)
        undoOpen = false
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = c.success, modifier = Modifier.size(18.dp))
            Text(
                if (reply.status == PreviewStatus.UNDONE) AssistantCopy.UNDO_DONE
                else AssistantCopy.DONE + if (PreviewCardPolicy.syncsToOthers(reply.card.kind)) " " + AssistantCopy.DONE_SYNC else "",
                style = MaterialTheme.typography.bodyMedium,
                color = c.textPrimary,
            )
        }
        when {
            reply.status == PreviewStatus.UNDOING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NuvioLoadingIndicator(size = 16.dp)
                Text("Putting it back…", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            undoOpen && reply.status == PreviewStatus.APPLIED && reply.failure?.copy != com.nuvio.app.features.assistant.api.FailureCopy.U1_UNDO_CHANGED -> QuietButton(AssistantCopy.UNDO, onClick = { controller.undo(turn.id) })
            reply.status == PreviewStatus.APPLIED -> Text(
                PreviewCardPolicy.doneFollowUp(reply.card.kind, undoWasOffered = extras?.undoOffered == true),
                style = MaterialTheme.typography.bodySmall,
                color = c.textMuted,
            )
            else -> Unit
        }
        // A failed Undo (U1, or the server down) says why; the change stays as it was applied.
        if (reply.status == PreviewStatus.APPLIED) reply.failure?.let { FailureCard(turn.id, it, newest = false, controller = controller, compact = true) }
    }
}

// ------------------------------------------------------------------ question and error cards

@Composable
internal fun QuestionCard(reply: Reply.Question, controller: AssistantChatController) {
    val c = MaterialTheme.nuvio.colors
    ThreadCard(quiet = reply.quiet) {
        Text(reply.text, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
        if (reply.quiet) {
            reply.picked?.let { StatusWord(Icons.Rounded.Check, it, null, tint = c.textSecondary) }
        } else {
            ChipRow(reply.choices, onChip = controller::send)
        }
    }
}

/** A row of PATTERN §6 as a card in the thread, with its actions. */
@Composable
internal fun FailureCard(turnId: String, failure: AssistantFailure, newest: Boolean, controller: AssistantChatController, compact: Boolean = false) {
    val c = MaterialTheme.nuvio.colors
    ThreadCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = c.warning, modifier = Modifier.size(18.dp))
            Text(AssistantCopy.failureTitle(failure.copy), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
        }
        Text(AssistantCopy.failureBody(failure.copy, failure), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        if (!compact) {
            val actions = failure.actions.filter { newest || it != com.nuvio.app.features.assistant.api.FailureAction.RETRY }
            if (actions.isNotEmpty()) DialogButtons {
                // Secondary actions first, the main one (Retry when it can help) last — the dialog button order.
                actions.drop(1).forEach { action ->
                    QuietButton(AssistantCopy.action(action), onClick = { controller.failureAction(turnId, action) })
                }
                val main = actions.first()
                DialogButton(
                    text = AssistantCopy.action(main),
                    onClick = { controller.failureAction(turnId, main) },
                    style = if (newest && failure.retry != RetryRule.Never) DialogButtonStyle.Primary else DialogButtonStyle.Secondary,
                )
            }
        }
    }
}
