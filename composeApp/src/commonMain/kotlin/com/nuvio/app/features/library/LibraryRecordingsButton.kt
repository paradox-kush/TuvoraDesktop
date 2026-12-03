package com.nuvio.app.features.library

import com.nuvio.app.core.ui.NuvioIconActionButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.recordings_title
import org.jetbrains.compose.resources.stringResource

/**
 * Library header shortcut to the Recordings page. Same icon-only pattern as Calendar and Downloads:
 * a recognisable camera glyph (not a bare dot) with a "Recordings" content description.
 */
@Composable
internal fun LibraryRecordingsButton(onClick: () -> Unit) {
    NuvioIconActionButton(
        icon = Icons.Rounded.Videocam,
        contentDescription = stringResource(Res.string.recordings_title),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = onClick,
    )
}
