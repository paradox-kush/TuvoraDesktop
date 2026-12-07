package com.nuvio.app.features.livetv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.nuvio.app.core.ui.ArrowKeyClaim
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.iptv.XtreamCatchUp.ProgrammeAction
import com.nuvio.app.features.iptv.XtreamProgram
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The guide's tap targets, at the level the viewer actually meets them.
 *
 * These matter more than usual because catch-up CHANGES a gesture people already use: the whole
 * programme lane was one tap target that switched channel. The rule is that only a cell with
 * somewhere else to go takes the tap, and everything else still falls through — so most of this
 * file is about what did NOT change.
 */
@OptIn(ExperimentalTestApi::class)
class LiveGuideGridUiTest {

    private val nowMs = 30L * 24 * 60 * 60 * 1000   // comfortably past epoch: degenerate-row rules bite at 0
    private val anchorMs = GuideTimeTravel.anchorForNow(nowMs)

    /**
     * One page back — where a just-finished programme is actually visible.
     *
     * The live window starts at the slot boundary BEFORE now and runs forward, which is what this
     * guide has always shown; finished programmes live to the left of it.
     */
    private val travelledAnchorMs = anchorMs - GuideTimeTravel.PAGE_MS

    private val channel = LiveGuideChannel(
        contentId = "live:account:2",
        name = "Channel Two",
        logo = null,
        streamId = 2,
        categoryId = "news",
    )
    private val archiveChannel = channel.copy(
        contentId = "live:account:3",
        name = "Archive One",
        streamId = 3,
        hasArchive = true,
    )
    private val programme = XtreamProgram(
        title = "Evening News",
        description = "",
        startMs = nowMs - 10 * 60_000L,
        endMs = nowMs + 20 * 60_000L,
        nowPlaying = true,
    )
    private val finished = XtreamProgram(
        title = "Gardeners World",
        description = "",
        startMs = nowMs - 90 * 60_000L,
        endMs = nowMs - 30 * 60_000L,
        nowPlaying = false,
    )

    private class Recorder {
        val selected = mutableListOf<LiveGuideChannel>()
        val actions = mutableListOf<Pair<XtreamProgram, ProgrammeAction>>()
        val travels = mutableListOf<Long>()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.showGuide(
        channels: List<LiveGuideChannel>,
        programmes: List<XtreamProgram>,
        recorder: Recorder,
        windowStartMs: Long = anchorMs,
        keys: LiveGuideKeys? = null,
    ) {
        setContent {
            NuvioTheme {
                LiveGuideGrid(
                    channels = channels,
                    currentContentId = "live:account:1",
                    nowMs = nowMs,
                    windowStartMs = windowStartMs,
                    catchUpDays = 0,
                    programmesOf = { programmes },
                    onNeedProgrammes = {},
                    onSelectChannel = recorder.selected::add,
                    onProgrammeAction = { _, programme, action -> recorder.actions.add(programme to action) },
                    onTravel = recorder.travels::add,
                    keys = keys,
                    showKeyCursor = keys != null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    // --- what must NOT change --------------------------------------------------------------

    /**
     * The airing programme on a channel with NO archive: nothing to replay, so the cell stays
     * inert and the lane's tap switches channel exactly as it always has.
     */
    @Test
    fun `clicking a programme block switches to its channel`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(channel), listOf(programme), recorder)

        onNodeWithText("Evening News").performClick()

        assertEquals(listOf(channel), recorder.selected)
        assertTrue(recorder.actions.isEmpty(), "a channel with no archive must offer no programme action")
    }

    @Test
    fun `clicking the channel cell still switches channel`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(channel), listOf(programme), recorder)

        onNodeWithText("Channel Two").performClick()

        assertEquals(listOf(channel), recorder.selected)
    }

    /**
     * A FINISHED programme on a channel with no archive is gone for good. It must not take the tap
     * and must not promise anything — the lane still switches channel.
     *
     * Shown in a TRAVELLED window: the live window begins at the half-hour boundary before now, so
     * a programme that ended half an hour ago is off its left edge. Reaching the past is what the
     * travel controls are for.
     */
    @Test
    fun `a finished programme without an archive stays inert`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(channel), listOf(finished), recorder, windowStartMs = travelledAnchorMs)

        onNodeWithText("Gardeners World").performClick()

        assertEquals(listOf(channel), recorder.selected)
        assertTrue(recorder.actions.isEmpty(), "no archive means no replay affordance")
    }

    // --- what catch-up adds ------------------------------------------------------------------

    /** Finished, on an archive channel: one press replays it. No sheet — there is one destination. */
    @Test
    fun `a finished programme on an archive channel replays`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(archiveChannel), listOf(finished), recorder, windowStartMs = travelledAnchorMs)

        onNodeWithText("Gardeners World").performClick()

        assertEquals(1, recorder.actions.size)
        assertEquals(ProgrammeAction.REPLAY, recorder.actions.single().second)
        assertTrue(recorder.selected.isEmpty(), "a replay must not also switch channel")
    }

    /** Airing, on an archive channel: the one state with two answers, so it opens the sheet. */
    @Test
    fun `the airing programme on an archive channel offers start over`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(archiveChannel), listOf(programme), recorder)

        onNodeWithText("Evening News").performClick()

        assertEquals(1, recorder.actions.size)
        assertEquals(ProgrammeAction.START_OVER, recorder.actions.single().second)
        assertTrue(recorder.selected.isEmpty(), "the sheet decides — the tap must not tune the channel")
    }

    /** The channel-level signal: an archive glyph beside the name, on that channel alone. */
    @Test
    fun `an archive channel is marked in the channel column`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(archiveChannel), listOf(programme), recorder)

        onNodeWithContentDescription("This channel keeps a replay archive").assertExists()
    }

    // --- travel ------------------------------------------------------------------------------

    @Test
    fun `the earlier control travels back a page`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(archiveChannel), listOf(programme), recorder)

        onNodeWithContentDescription("Earlier").performClick()

        assertEquals(listOf(anchorMs - GuideTimeTravel.PAGE_MS), recorder.travels)
    }

    /** On the live window there is nowhere forward to go, so the control does nothing. */
    @Test
    fun `the later control is inert on the live window`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(listOf(archiveChannel), listOf(programme), recorder)

        onNodeWithContentDescription("Later").performClick()

        assertTrue(recorder.travels.isEmpty(), "the live window has nowhere later to travel")
    }

    /** Travelled away from now, the guide says so and offers one tap back. */
    @Test
    fun `a travelled window offers a way back to now`() = runComposeUiTest {
        val recorder = Recorder()
        showGuide(
            listOf(archiveChannel),
            listOf(programme),
            recorder,
            windowStartMs = anchorMs - 4 * GuideTimeTravel.PAGE_MS,
        )

        onNodeWithText("Back to now").performClick()

        assertEquals(listOf(anchorMs), recorder.travels)
    }

    // --- keyboard / gamepad (desktop) ----------------------------------------------------------
    //
    // Enter must do exactly what a click on the same cell does; the cursor itself is GuideKeyNav's
    // (GuideKeyNavTest). On desktop the controller focus engine feeds these keys in.

    @Test
    fun `Enter switches to the channel under the cursor`() = runComposeUiTest {
        val recorder = Recorder()
        val keys = LiveGuideKeys()
        showGuide(listOf(channel, archiveChannel.copy(hasArchive = false)), listOf(programme), recorder, keys = keys)

        runOnIdle { assertTrue(keys.activate()) }

        assertEquals(listOf(channel), recorder.selected)
    }

    @Test
    fun `Down then Enter switches to the next channel`() = runComposeUiTest {
        val recorder = Recorder()
        val keys = LiveGuideKeys()
        val second = archiveChannel.copy(hasArchive = false)
        showGuide(listOf(channel, second), listOf(programme), recorder, keys = keys)

        runOnIdle { assertTrue(keys.move(GuideKeyNav.Key.DOWN)) }
        runOnIdle { keys.activate() }

        assertEquals(listOf(second), recorder.selected)
    }

    @Test
    fun `keys at the guide's edge are left for the rest of the app`() = runComposeUiTest {
        val recorder = Recorder()
        val keys = LiveGuideKeys()
        showGuide(listOf(channel), listOf(programme), recorder, keys = keys)

        runOnIdle {
            assertEquals(false, keys.move(GuideKeyNav.Key.UP), "Up from the top row must not be swallowed")
            assertEquals(false, keys.move(GuideKeyNav.Key.DOWN), "Down from the last row must not be swallowed")
        }
    }

    /** Same as clicking it: a finished programme on an archive channel replays, and does not also tune the channel. */
    @Test
    fun `Enter on a finished archive programme replays it`() = runComposeUiTest {
        val recorder = Recorder()
        val keys = LiveGuideKeys()
        showGuide(listOf(archiveChannel), listOf(finished), recorder, windowStartMs = travelledAnchorMs, keys = keys)

        runOnIdle {
            keys.ensureCursor()
            // One page back still shows now (the window is longer than a page), so the cursor
            // starts at now, in the gap after the finished programme; Left steps onto it.
            assertEquals(nowMs, keys.cursor?.timeMs)
            assertTrue(keys.move(GuideKeyNav.Key.LEFT))
            assertEquals(finished.startMs, keys.cursor?.timeMs)
        }
        runOnIdle { keys.activate() }

        assertEquals(listOf(ProgrammeAction.REPLAY), recorder.actions.map { it.second })
        assertTrue(recorder.selected.isEmpty(), "a replay must not also switch channel")
    }

    @Test
    fun `the key menu opens the channel menu`() = runComposeUiTest {
        val opened = mutableListOf<LiveGuideChannel>()
        val keys = LiveGuideKeys()
        setContent {
            NuvioTheme {
                LiveGuideGrid(
                    channels = listOf(channel),
                    currentContentId = channel.contentId,
                    nowMs = nowMs,
                    windowStartMs = anchorMs,
                    catchUpDays = 0,
                    programmesOf = { listOf(programme) },
                    onNeedProgrammes = {},
                    onSelectChannel = {},
                    onLongPressChannel = opened::add,
                    onProgrammeAction = { _, _, _ -> },
                    onTravel = {},
                    keys = keys,
                    showKeyCursor = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        runOnIdle { assertTrue(keys.openChannelMenu()) }

        assertEquals(listOf(channel), opened)
    }

    /**
     * The desktop path end to end: the focused guide takes the arrows before Compose focus search
     * (which would jump out of the grid), and a real Enter key does what a click does.
     */
    @Test
    fun `the guide focuses itself, claims the arrows, and Enter watches`() = runComposeUiTest {
        val recorder = Recorder()
        val keys = LiveGuideKeys()
        val second = archiveChannel.copy(hasArchive = false)
        var focused = false
        setContent {
            NuvioTheme {
                LiveGuideGrid(
                    channels = listOf(channel, second),
                    currentContentId = channel.contentId,
                    nowMs = nowMs,
                    windowStartMs = anchorMs,
                    catchUpDays = 0,
                    programmesOf = { listOf(programme) },
                    onNeedProgrammes = {},
                    onSelectChannel = recorder.selected::add,
                    onProgrammeAction = { _, programme, action -> recorder.actions.add(programme to action) },
                    onTravel = {},
                    keys = keys,
                    showKeyCursor = focused,
                    modifier = Modifier.fillMaxSize().testTag("guide").liveGuideKeyFocus(keys, onFocused = { focused = it }),
                )
            }
        }

        // No click, no Tab: docked under the player the guide must take focus by itself, or the
        // arrows stay with seek and volume and keyboard users cannot reach it.
        runOnIdle {
            assertTrue(focused, "the guide must take focus when it appears")
            assertEquals(true, ArrowKeyClaim.handler?.invoke(FocusDirection.Down), "Down moves the cursor inside the guide")
            assertEquals(false, ArrowKeyClaim.handler?.invoke(FocusDirection.Down), "Down from the last row leaves the guide")
        }
        onNodeWithTag("guide").performKeyInput { pressKey(Key.Enter) }

        assertEquals(listOf(second), recorder.selected)
    }

    /** Desktop: keys arrive from the player's controls page as screenKey codes, not as Compose key events. */
    @Test
    fun `screen keys from the player page drive the cursor`() = runComposeUiTest {
        val recorder = Recorder()
        val keys = LiveGuideKeys()
        val second = archiveChannel.copy(hasArchive = false)
        showGuide(listOf(channel, second), listOf(programme), recorder, keys = keys)

        runOnIdle {
            assertTrue(keys.onScreenKey(LiveGuideKeys.SCREEN_KEY_DOWN))
            assertEquals(false, keys.onScreenKey(LiveGuideKeys.SCREEN_KEY_DOWN), "the last row holds the cursor")
            assertEquals(false, keys.onScreenKey(0), "an unknown code does nothing")
            assertTrue(keys.onScreenKey(LiveGuideKeys.SCREEN_KEY_ENTER))
        }

        assertEquals(listOf(second), recorder.selected)
    }
}
