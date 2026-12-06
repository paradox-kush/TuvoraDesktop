package com.nuvio.app.features.notifications

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.app.core.ui.NuvioActionLabel
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_livetv_catchup_watch
import nuvio.composeapp.generated.resources.programme_reminder_card_dismiss
import nuvio.composeapp.generated.resources.programme_reminder_card_now
import nuvio.composeapp.generated.resources.programme_reminder_card_soon
import org.jetbrains.compose.resources.stringResource

private val CARD_MAX_WIDTH = 420.dp
private const val MINUTE_MS = 60_000L

/**
 * F5 reminders on Desktop (no OS delivery, see ProgrammeReminderPlatform.desktop): an in-app card over every screen
 * from 5 min before the airing to 2 min after it starts — "Starts in N min" / "Starting now", Watch + Dismiss.
 * Which card shows is [ProgrammeReminderPolicy.due]; the host sleeps until [ProgrammeReminderPolicy.nextDueAtMs]
 * (or the reminder list changes) and only ticks per minute while a card is on screen, to keep "N min" honest.
 * Bound to the window being RESUMED; no I/O here.
 */
@Composable
internal fun ProgrammeReminderCardHost(
    onWatch: (channelContentId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) { ProgrammeReminders.ensureLoaded() }
    val reminders by ProgrammeReminders.reminders.collectAsStateWithLifecycle()
    var nowMs by remember { mutableLongStateOf(ProgrammeReminders.clock()) }
    var dismissed by remember { mutableStateOf(emptySet<String>()) }
    val shown = ProgrammeReminderPolicy.due(reminders, nowMs, dismissed).firstOrNull()

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(reminders, shown?.id, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            nowMs = ProgrammeReminders.clock()
            val now = nowMs
            val next = ProgrammeReminderPolicy.nextDueAtMs(reminders, now)
            val wake = when {
                shown != null -> minOf(next ?: Long.MAX_VALUE, now + MINUTE_MS - (now % MINUTE_MS))
                else -> next ?: return@repeatOnLifecycle // nothing pending: wait for the list to change
            }
            delay((wake - now).coerceAtLeast(1L))
            nowMs = ProgrammeReminders.clock()
        }
    }

    val tokens = MaterialTheme.nuvio
    AnimatedVisibility(
        visible = shown != null,
        modifier = modifier,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
    ) {
        val reminder = shown ?: return@AnimatedVisibility
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = tokens.spacing.screenHorizontal, vertical = NuvioTokens.Space.s8),
            contentAlignment = Alignment.TopEnd,
        ) {
            Surface(
                modifier = Modifier.widthIn(max = CARD_MAX_WIDTH).fillMaxWidth(),
                shape = tokens.shapes.card,
                color = tokens.colors.surfacePopover,
                tonalElevation = tokens.elevation.playerControls,
                shadowElevation = tokens.elevation.modal,
            ) {
                Row(
                    modifier = Modifier.padding(NuvioTokens.Space.s12),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = reminder.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = (if (ProgrammeReminderPolicy.hasStarted(reminder, nowMs)) {
                                stringResource(Res.string.programme_reminder_card_now)
                            } else {
                                stringResource(Res.string.programme_reminder_card_soon, ProgrammeReminderPolicy.minutesUntil(reminder, nowMs))
                            }) + " · " + reminder.channelName,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    NuvioActionLabel(
                        text = stringResource(Res.string.compose_livetv_catchup_watch),
                        modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8, vertical = NuvioTokens.Space.s8),
                        onClick = {
                            dismissed = dismissed + reminder.id
                            onWatch(reminder.channelContentId)
                        },
                    )
                    NuvioActionLabel(
                        text = stringResource(Res.string.programme_reminder_card_dismiss),
                        modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8, vertical = NuvioTokens.Space.s8),
                        onClick = { dismissed = dismissed + reminder.id },
                    )
                }
            }
        }
    }
}
