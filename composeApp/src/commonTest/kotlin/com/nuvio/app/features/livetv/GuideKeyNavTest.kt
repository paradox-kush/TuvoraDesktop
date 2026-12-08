package com.nuvio.app.features.livetv

import com.nuvio.app.features.iptv.XtreamProgram
import com.nuvio.app.features.livetv.GuideKeyNav.Cursor
import com.nuvio.app.features.livetv.GuideKeyNav.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The guide's key cursor: EPG semantics (Up/Down keep the time, Left/Right step programmes), null at every edge. */
class GuideKeyNavTest {

    private val min = 60_000L
    private val windowStart = 1_000L * min
    private val windowEnd = windowStart + 180 * min

    private fun p(title: String, startMin: Long, endMin: Long) =
        XtreamProgram(title = title, description = "", startMs = windowStart + startMin * min, endMs = windowStart + endMin * min, nowPlaying = false)

    // 0-30, 30-60, 60-120 (inside the window), plus one that began before the window and one after it.
    private val row = listOf(
        p("Before", -60, 0),
        p("A", 0, 30),
        p("B", 30, 60),
        p("C", 60, 120),
        p("After", 200, 230),
    )

    private fun move(c: Cursor, key: Key, programmes: List<XtreamProgram>? = row, rows: Int = 5) =
        GuideKeyNav.move(c, key, rows, programmes, windowStart, windowEnd)

    @Test
    fun `starts on the playing channel at now`() {
        val now = windowStart + 40 * min
        assertEquals(Cursor(3, now), GuideKeyNav.start(rowCount = 10, playingRow = 3, nowMs = now, windowStartMs = windowStart, windowEndMs = windowEnd))
    }

    @Test
    fun `starts on the top row when the playing channel is not in the list`() {
        assertEquals(0, GuideKeyNav.start(10, playingRow = -1, nowMs = windowStart, windowStartMs = windowStart, windowEndMs = windowEnd)?.row)
    }

    @Test
    fun `a travelled window starts at its own start, not at now`() {
        val now = windowEnd + 300 * min
        assertEquals(windowStart, GuideKeyNav.start(3, 0, now, windowStart, windowEnd)?.timeMs)
    }

    @Test
    fun `no rows means no cursor`() {
        assertNull(GuideKeyNav.start(0, 0, windowStart, windowStart, windowEnd))
    }

    @Test
    fun `up and down keep the time`() {
        val c = Cursor(2, windowStart + 45 * min)
        assertEquals(Cursor(1, c.timeMs), move(c, Key.UP))
        assertEquals(Cursor(3, c.timeMs), move(c, Key.DOWN))
    }

    @Test
    fun `up from the top row and down from the last leave the guide`() {
        assertNull(move(Cursor(0, windowStart), Key.UP))
        assertNull(move(Cursor(4, windowStart), Key.DOWN, rows = 5))
    }

    @Test
    fun `right steps to the next programme's start`() {
        assertEquals(windowStart + 30 * min, move(Cursor(0, windowStart + 10 * min), Key.RIGHT)?.timeMs)
        assertEquals(windowStart + 60 * min, move(Cursor(0, windowStart + 30 * min), Key.RIGHT)?.timeMs)
    }

    @Test
    fun `left steps to the previous programme's start`() {
        assertEquals(windowStart + 30 * min, move(Cursor(0, windowStart + 75 * min), Key.LEFT)?.timeMs)
        assertEquals(windowStart, move(Cursor(0, windowStart + 45 * min), Key.LEFT)?.timeMs)
    }

    @Test
    fun `left from the first programme in the window leaves the guide`() {
        // "Before" ends exactly at the window's start, so it is off screen: nothing to step to.
        assertNull(move(Cursor(0, windowStart + 5 * min), Key.LEFT))
    }

    @Test
    fun `right never steps past the window's end`() {
        // C ends at 120; "After" starts at 200, after the 180-minute window.
        assertNull(move(Cursor(0, windowStart + 90 * min), Key.RIGHT))
    }

    @Test
    fun `a programme that began before the window lands at the window's start`() {
        val straddling = listOf(p("Long", -30, 20), p("Next", 20, 50))
        assertEquals(windowStart, move(Cursor(0, windowStart + 25 * min), Key.LEFT, straddling)?.timeMs)
    }

    @Test
    fun `a gap steps to the programmes on either side`() {
        val gappy = listOf(p("A", 0, 30), p("B", 90, 120))
        val inGap = Cursor(0, windowStart + 50 * min)
        assertEquals(windowStart + 90 * min, move(inGap, Key.RIGHT, gappy)?.timeMs)
        assertEquals(windowStart, move(inGap, Key.LEFT, gappy)?.timeMs)
    }

    @Test
    fun `a row without guide data has nowhere to go sideways`() {
        val c = Cursor(1, windowStart + 10 * min)
        assertNull(move(c, Key.LEFT, programmes = null))
        assertNull(move(c, Key.RIGHT, programmes = emptyList()))
        assertEquals(Cursor(2, c.timeMs), move(c, Key.DOWN, programmes = null))
    }

    @Test
    fun `programmeAt finds what airs at the cursor and ignores what is off screen`() {
        assertEquals("B", GuideKeyNav.programmeAt(row, windowStart + 45 * min, windowStart, windowEnd)?.title)
        assertNull(GuideKeyNav.programmeAt(row, windowStart + 150 * min, windowStart, windowEnd))
    }

    @Test
    fun `clampTime pulls a time outside the window to its start`() {
        assertEquals(windowStart, GuideKeyNav.clampTime(windowEnd, windowStart, windowEnd))
        assertEquals(windowStart, GuideKeyNav.clampTime(windowStart - 1, windowStart, windowEnd))
        assertEquals(windowStart + 5, GuideKeyNav.clampTime(windowStart + 5, windowStart, windowEnd))
    }
}
