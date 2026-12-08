package com.nuvio.app.core.contracts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.StateFlow

/**
 * UI slot for Tuvora Assistant's side panel (PATTERN §4.2). The shared shell hosts it without importing the
 * assistant feature (ArchitectureTest R2b). Nothing registered → no panel, no entry point, nothing drawn.
 */
interface AssistantPanelHost {
    /** Whether the panel is open; the sidebar's "Ask" item shows it as selected. */
    val isOpen: StateFlow<Boolean>

    /** Opens or closes the panel. The chat is kept either way (§2.3). */
    fun toggle()

    /**
     * Wraps the app's content: a right-hand panel that pushes [content] aside (or overlays it below 900 dp), plus the
     * ⌘J / Ctrl+J shortcut. Draws [content] unchanged while the panel is closed. A poster in an answer calls
     * [onOpenTitle] with the app's own content type and id, so the shell opens its details page (the panel never
     * navigates itself). "Sign in to Tuvora" (the F17 gate, or the failure card) closes the panel and calls
     * [onOpenSignIn]; the shell opens Settings > Account.
     */
    @Composable
    fun Frame(
        onOpenTitle: (type: String, id: String, name: String) -> Unit,
        onOpenSignIn: () -> Unit,
        content: @Composable () -> Unit,
    )

    /** The "Ask" pill for the top-bar navigation layout (the sidebar layout draws its own item). */
    @Composable
    fun EntryButton(modifier: Modifier)
}

object AssistantPanelAccess {
    private var host: AssistantPanelHost? = null
    fun register(h: AssistantPanelHost) { host = h }
    fun current(): AssistantPanelHost? = host
    fun resetForTest() { host = null }
}
