package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio

// Kit K3 / DR-29: the assistant is built from upstream components only — NuvioSurfaceCard (D1), Chip (C5),
// DialogButton Secondary (B2) / Destructive (B5), NuvioIconActionButton (B4), NuvioInputField (C1), DialogSurface (E2).
// No hand-built cards, chips or buttons, no colour or radius literals.

/** A card in the thread: upstream's surface card (D1). [quiet] cards (settled previews, answered questions) are the same card. */
@Composable
internal fun ThreadCard(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") quiet: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    NuvioSurfaceCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8), content = content)
    }
}

/** A chip: the next message when pressed (§3.0). Upstream's chip (C5). */
@Composable
internal fun ChipPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Chip(label = text, selected = false, onClick = onClick, modifier = modifier)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(chips: List<String>, onChip: (String) -> Unit, modifier: Modifier = Modifier) {
    if (chips.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        chips.forEach { ChipPill(it, onClick = { onChip(it) }) }
    }
}

/** The secondary button (B2): phone and desktop use `DialogButtonStyle.Secondary` outside dialogs too. */
@Composable
internal fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    DialogButton(text = text, onClick = onClick, modifier = modifier, style = DialogButtonStyle.Secondary, enabled = enabled)
}

/** A status word with its icon — never colour alone (§3.0.1 diff language). */
@Composable
internal fun StatusWord(icon: ImageVector, word: String, line: String?, tint: Color = MaterialTheme.nuvio.colors.textSecondary) {
    val c = MaterialTheme.nuvio.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(NuvioTokens.Icon.sm))
        Text(word, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = tint)
        if (line != null) {
            Text("· $line", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }
    }
}

/** The one text link (B3): "Manage usage", sources. */
@Composable
internal fun LinkText(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.nuvio.colors
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(textDecoration = TextDecoration.Underline),
        color = c.textSecondary,
        modifier = modifier
            .clip(MaterialTheme.nuvio.shapes.chip)
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s2, vertical = NuvioTokens.Space.s2),
    )
}
