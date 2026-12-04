package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio

internal val CardShape = RoundedCornerShape(16.dp)
internal val BubbleShape = RoundedCornerShape(18.dp)
internal val PillShape = RoundedCornerShape(50)

/** A card in the thread: surface, hairline border, 16 dp corners. */
@Composable
internal fun ThreadCard(
    modifier: Modifier = Modifier,
    quiet: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = MaterialTheme.nuvio.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(if (quiet) Color.Transparent else c.surface)
            .border(1.dp, if (quiet) c.borderSubtle else c.borderSubtle.copy(alpha = 0.9f), CardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** A chip: the next message when pressed (§3.0). */
@Composable
internal fun ChipPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.nuvio.colors
    Box(
        modifier = modifier
            .clip(PillShape)
            .border(1.dp, c.borderDefault, PillShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = c.textPrimary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(chips: List<String>, onChip: (String) -> Unit, modifier: Modifier = Modifier) {
    if (chips.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEach { ChipPill(it, onClick = { onChip(it) }) }
    }
}

@Composable
internal fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = MaterialTheme.nuvio.colors
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 40.dp),
        shape = PillShape,
        border = BorderStroke(1.dp, c.borderDefault),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** A status word with its icon — never colour alone (§3.0.1 diff language). */
@Composable
internal fun StatusWord(icon: ImageVector, word: String, line: String?, tint: Color = MaterialTheme.nuvio.colors.textSecondary) {
    val c = MaterialTheme.nuvio.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(word, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = tint)
        if (line != null) {
            Text("· $line", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }
    }
}

@Composable
internal fun LinkText(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.nuvio.colors
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
        color = c.textSecondary,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 2.dp),
    )
}
