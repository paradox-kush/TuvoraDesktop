package com.nuvio.app.features.livetv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.nuvio.app.core.ui.nuvioClaimArrowKeys
import com.nuvio.app.features.iptv.XtreamCatchUp
import com.nuvio.app.features.iptv.XtreamProgram

/**
 * The guide's keyboard cursor: [GuideKeyNav] bound to what the grid currently shows.
 *
 * The grid binds its rows, window and tap callbacks on every composition ([bind]); the host feeds
 * keys in ([move], [activate], [openChannelMenu]). Each answers false when it did nothing, so the
 * host can let the key go elsewhere. On desktop the host is [liveGuideKeyFocus]: the guide is one
 * Compose focus target, and the desktop key and gamepad bridge hands it the arrows first.
 *
 * Enter does exactly what a click does on the same cell: a programme with something to replay
 * replays (or offers Start over), and anything else switches to the channel.
 */
@Stable
class LiveGuideKeys {

    internal class Binding(
        val rows: List<LiveGuideChannel>,
        val playingContentId: String,
        val programmesOf: (String) -> List<XtreamProgram>?,
        val nowMs: Long,
        val windowStartMs: Long,
        val windowEndMs: Long,
        val onSelectChannel: (LiveGuideChannel) -> Unit,
        val onProgrammeAction: (LiveGuideChannel, XtreamProgram, XtreamCatchUp.ProgrammeAction) -> Unit,
        val onChannelMenu: (LiveGuideChannel) -> Unit,
    )

    /** Null until the guide is first navigated by key. */
    var cursor by mutableStateOf<GuideKeyNav.Cursor?>(null)
        private set

    /** The cursor's channel, so the cursor stays on it when rows are filtered, re-sorted or hidden. */
    private var cursorContentId: String? = null

    internal var binding: Binding? = null

    /** Starts the cursor if it has none yet (the guide just took keyboard focus). */
    fun ensureCursor() {
        val b = binding ?: return
        resolve(b)?.let { place(it, b) }
    }

    fun move(key: GuideKeyNav.Key): Boolean {
        val b = binding ?: return false
        val from = resolve(b) ?: return false
        place(from, b)
        val to = GuideKeyNav.move(
            cursor = from,
            key = key,
            rowCount = b.rows.size,
            programmes = b.programmesOf(b.rows[from.row].contentId),
            windowStartMs = b.windowStartMs,
            windowEndMs = b.windowEndMs,
        ) ?: return false
        place(to, b)
        return true
    }

    fun activate(): Boolean {
        val b = binding ?: return false
        val at = resolve(b) ?: return false
        place(at, b)
        val channel = b.rows[at.row]
        val programme = GuideKeyNav.programmeAt(b.programmesOf(channel.contentId), at.timeMs, b.windowStartMs, b.windowEndMs)
        val action = programme?.let {
            XtreamCatchUp.actionFor(
                programmeStartMs = it.startMs,
                programmeEndMs = it.endMs,
                nowMs = b.nowMs,
                hasArchive = channel.hasArchive,
                catchUpDays = channel.catchUpDays,
                programmeHasArchive = it.hasArchive,
            )
        }
        if (programme != null && (action == XtreamCatchUp.ProgrammeAction.REPLAY || action == XtreamCatchUp.ProgrammeAction.START_OVER)) {
            b.onProgrammeAction(channel, programme, action)
        } else {
            b.onSelectChannel(channel)
        }
        return true
    }

    /**
     * A key the desktop player's controls page forwarded (it holds the keyboard while the player is
     * on screen, docked guide included): 1-4 Up/Down/Left/Right, 5 Enter, 6 the menu key. The codes
     * are the page's (`screenKeyForEvent` in player-ui/controls.js). False when nothing happened.
     */
    fun onScreenKey(code: Int): Boolean = when (code) {
        SCREEN_KEY_UP -> move(GuideKeyNav.Key.UP)
        SCREEN_KEY_DOWN -> move(GuideKeyNav.Key.DOWN)
        SCREEN_KEY_LEFT -> move(GuideKeyNav.Key.LEFT)
        SCREEN_KEY_RIGHT -> move(GuideKeyNav.Key.RIGHT)
        SCREEN_KEY_ENTER -> activate()
        SCREEN_KEY_MENU -> openChannelMenu()
        else -> false
    }

    /** The keyboard's long-press: the channel menu (Favourite, Hide, Move). */
    fun openChannelMenu(): Boolean {
        val b = binding ?: return false
        val at = resolve(b) ?: return false
        b.onChannelMenu(b.rows[at.row])
        return true
    }

    companion object {
        const val SCREEN_KEY_UP = 1
        const val SCREEN_KEY_DOWN = 2
        const val SCREEN_KEY_LEFT = 3
        const val SCREEN_KEY_RIGHT = 4
        const val SCREEN_KEY_ENTER = 5
        const val SCREEN_KEY_MENU = 6
    }

    /** The cursor re-anchored to the rows and window on screen now, or a fresh start. */
    private fun resolve(b: Binding): GuideKeyNav.Cursor? {
        if (b.rows.isEmpty()) return null
        val current = cursor ?: return GuideKeyNav.start(
            rowCount = b.rows.size,
            playingRow = b.rows.indexOfFirst { it.contentId == b.playingContentId },
            nowMs = b.nowMs,
            windowStartMs = b.windowStartMs,
            windowEndMs = b.windowEndMs,
        )
        val byChannel = cursorContentId?.let { id -> b.rows.indexOfFirst { it.contentId == id } } ?: -1
        val row = if (byChannel >= 0) byChannel else current.row.coerceIn(0, b.rows.size - 1)
        return GuideKeyNav.Cursor(row, GuideKeyNav.clampTime(current.timeMs, b.windowStartMs, b.windowEndMs))
    }

    private fun place(c: GuideKeyNav.Cursor, b: Binding) {
        if (cursor != c) cursor = c
        cursorContentId = b.rows[c.row].contentId
    }
}

/**
 * Makes the guide one keyboard focus target driven by [keys]: arrows move the cursor (and leave
 * the guide at its edges), Enter or gamepad A does what a click does, and the Menu key or
 * Shift+F10 opens the channel menu. The guide takes focus when it appears (it sits docked under
 * the player, where the arrows would otherwise seek and change volume), and a press anywhere in
 * it focuses it again, so the keys carry on from what was just clicked. [onFocused] reports
 * whether the guide holds focus.
 */
fun Modifier.liveGuideKeyFocus(keys: LiveGuideKeys, onFocused: (Boolean) -> Unit): Modifier = composed {
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { runCatching { requester.requestFocus() } }
    this
        .pointerInput(requester) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                runCatching { requester.requestFocus() }
            }
        }
        .focusRequester(requester)
        .onFocusChanged { onFocused(it.isFocused) }
        .nuvioClaimArrowKeys { direction ->
            val key = when (direction) {
                FocusDirection.Up -> GuideKeyNav.Key.UP
                FocusDirection.Down -> GuideKeyNav.Key.DOWN
                FocusDirection.Left -> GuideKeyNav.Key.LEFT
                FocusDirection.Right -> GuideKeyNav.Key.RIGHT
                else -> return@nuvioClaimArrowKeys false
            }
            keys.move(key)
        }
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when {
                event.key == Key.Enter || event.key == Key.NumPadEnter -> keys.activate()
                event.key == Key.Menu || (event.isShiftPressed && event.key == Key.F10) -> keys.openChannelMenu()
                else -> false
            }
        }
        .focusable()
}

/**
 * Where a key forwarded by the desktop player's controls page goes on the Live TV screen: the guide,
 * or the channel menu / programme sheet open over it. Pure, so the split is tested without a player.
 */
object LiveScreenKeyRoute {
    sealed interface Target {
        data class Guide(val code: Int) : Target
        data class SheetMove(val key: GuideKeyNav.Key) : Target
        data object SheetPress : Target
        data object Ignore : Target
    }

    fun route(code: Int, sheetOpen: Boolean): Target {
        if (!sheetOpen) return Target.Guide(code)
        return when (code) {
            LiveGuideKeys.SCREEN_KEY_UP -> Target.SheetMove(GuideKeyNav.Key.UP)
            LiveGuideKeys.SCREEN_KEY_DOWN -> Target.SheetMove(GuideKeyNav.Key.DOWN)
            LiveGuideKeys.SCREEN_KEY_LEFT -> Target.SheetMove(GuideKeyNav.Key.LEFT)
            LiveGuideKeys.SCREEN_KEY_RIGHT -> Target.SheetMove(GuideKeyNav.Key.RIGHT)
            LiveGuideKeys.SCREEN_KEY_ENTER -> Target.SheetPress
            // The menu key over an open menu, or anything unknown: nothing, and never the guide behind it.
            else -> Target.Ignore
        }
    }
}
