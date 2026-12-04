package com.nuvio.app.features.assistant.internal

import com.nuvio.app.features.assistant.api.CollectionPreview
import com.nuvio.app.features.assistant.api.PreviewCard
import com.nuvio.app.features.assistant.api.PreviewKind
import com.nuvio.app.features.assistant.api.ToolCard
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Turns the server's preview card into the thread's [PreviewCard] (PATTERN §3.0.1): the caption, the summary line
 * built from the server's `summary` counts, the surface to pull after Apply, and the local refine chips. Pure.
 *
 * The caption is the device's words, never the model's, so it states exactly what the card would change.
 */
object PreviewCardPolicy {
    data class Built(
        val card: PreviewCard,
        val collections: List<CollectionPreview>,
        /** The lines under the caption (one per changed thing); empty when the summary says it all. */
        val details: List<String>,
        val chips: List<String>,
    )

    fun build(previewTool: String, server: ToolCard.Preview, nowMs: Long): Built {
        val applyTool = server.apply?.tool.orEmpty()
        val kind = kindOf(previewTool, applyTool)
        val first = server.collections.firstOrNull()
        val caption = when (kind) {
            PreviewKind.COLLECTION -> when {
                first == null -> "Changes to your collections"
                first.isNew -> "A new collection: ${first.title}"
                else -> "Changes to ${first.title}"
            }
            PreviewKind.HOME_LAYOUT -> "Changes to your Home rows"
            PreviewKind.FAVOURITES -> "Changes to your favourite channels"
            PreviewKind.PLAYLISTS -> "Changes to your playlists"
            PreviewKind.LIVE_TV -> "Changes to Live TV"
            PreviewKind.DELETE -> deleteCaption(applyTool)
        }
        val card = PreviewCard(
            kind = kind,
            caption = caption,
            summary = summaryLine(server.preview),
            apply = server.apply,
            destructive = server.destructive,
            createdAtMs = nowMs,
            // S2 (server-side undo for these kinds) is not built yet; Live TV's undo_ops path is not wired on the
            // device either. Until then the Done line names the manual route (§3.0.1 "Undo").
            undoSupported = false,
            target = if (kind == PreviewKind.COLLECTION) first?.id else null,
        )
        return Built(card, server.collections, details(server.preview), chipsFor(kind))
    }

    fun kindOf(previewTool: String, applyTool: String = ""): PreviewKind = when {
        "delete" in applyTool || "reset" in applyTool || "delete" in previewTool -> PreviewKind.DELETE
        "collection" in previewTool -> PreviewKind.COLLECTION
        "home_layout" in previewTool -> PreviewKind.HOME_LAYOUT
        "favourites" in previewTool -> PreviewKind.FAVOURITES
        "playlist" in previewTool -> PreviewKind.PLAYLISTS
        else -> PreviewKind.LIVE_TV
    }

    /**
     * AppliedSurfaceRefresh: the one sync surface the apply touched (PATTERN §3.0: collection → `collections`, Home
     * layout → `home_catalog_settings`, Live TV → `iptv_overlay`, playlist → `iptv_playlists`, favourites → `library`).
     */
    fun surfaceFor(kind: PreviewKind, applyTool: String): String = when (kind) {
        PreviewKind.COLLECTION -> "collections"
        PreviewKind.HOME_LAYOUT -> "home_catalog_settings"
        PreviewKind.FAVOURITES -> "library"
        PreviewKind.PLAYLISTS -> "iptv_playlists"
        PreviewKind.LIVE_TV -> "iptv_overlay"
        PreviewKind.DELETE -> when {
            "collection" in applyTool -> "collections"
            "playlist" in applyTool -> "iptv_playlists"
            else -> "iptv_overlay"
        }
    }

    /** "Done. It's on all your devices." + where to change it by hand while Undo is not offered (§3.0.1). */
    fun manualRoute(kind: PreviewKind): String = when (kind) {
        PreviewKind.COLLECTION -> "Change it any time under Collections."
        PreviewKind.HOME_LAYOUT -> "Change it any time in Settings › Home rows."
        PreviewKind.FAVOURITES, PreviewKind.LIVE_TV -> "Change it any time in Live TV."
        PreviewKind.PLAYLISTS -> "Change it any time in IPTV settings."
        PreviewKind.DELETE -> "This can't be undone here."
    }

    /** Collections and Home sync to the other devices through Realtime. */
    fun syncsToOthers(kind: PreviewKind): Boolean = kind == PreviewKind.COLLECTION || kind == PreviewKind.HOME_LAYOUT

    /** "1 collection created · 3 tabs added" from `summary`: an object of counts (zeros left out), or a sentence. */
    fun summaryLine(preview: JsonObject): String {
        val summary = preview["summary"]
        if (summary is JsonPrimitive && summary.isString) return summary.content
        val counts = (summary as? JsonObject) ?: return ""
        return counts.mapNotNull { (key, value) ->
            val n = (value as? JsonPrimitive)?.doubleOrNull?.toLong() ?: return@mapNotNull null
            if (n <= 0) null else "$n ${phrase(key, n)}"
        }.joinToString(" · ")
    }

    private fun details(preview: JsonObject): List<String> {
        val warnings = (preview["warnings"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return warnings.take(4)
    }

    /** `rows_moved` → "rows moved"; one → "row moved". */
    internal fun phrase(key: String, n: Long): String {
        val words = key.split('_').filter { it.isNotEmpty() }.toMutableList()
        if (words.isEmpty()) return key
        if (n == 1L && words.size > 1 && words[0].endsWith("s") && !words[0].endsWith("ss")) words[0] = words[0].dropLast(1)
        return words.joinToString(" ")
    }

    private fun deleteCaption(applyTool: String): String = when {
        "playlist" in applyTool -> "Delete a playlist"
        "collection" in applyTool -> "Delete a collection"
        "reset" in applyTool -> "Reset Live TV to how it came"
        else -> "Delete a Live TV group"
    }

    private fun chipsFor(kind: PreviewKind): List<String> = when (kind) {
        PreviewKind.COLLECTION -> listOf("Only films", "Fewer tabs", "Add a tab for…")
        PreviewKind.HOME_LAYOUT -> listOf("Put Continue Watching first", "Hide rows I never open")
        PreviewKind.FAVOURITES -> listOf("Keep my sports channels")
        PreviewKind.PLAYLISTS -> emptyList()
        PreviewKind.LIVE_TV -> listOf("Keep the sports group")
        PreviewKind.DELETE -> emptyList()
    }
}
