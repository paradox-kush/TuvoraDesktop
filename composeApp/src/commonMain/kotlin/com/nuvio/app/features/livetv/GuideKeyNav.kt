package com.nuvio.app.features.livetv

import com.nuvio.app.features.iptv.XtreamProgram

/**
 * Where the keyboard (or gamepad) cursor goes in the Live TV guide. Pure: no Compose, no player.
 *
 * The cursor is a channel row plus a point in time, the way an EPG remote works (and NuvioTV's
 * D-pad guide): Up and Down keep the time, so the cursor lands on whatever airs at that moment on
 * the next channel, and Left and Right step programme by programme along the row. A row with no
 * guide data has one block, so Left and Right have nowhere to go on it.
 *
 * Every move answers null at an edge. The caller then reports the key as unhandled, so focus can
 * leave the guide (Left from the first programme reaches the sidebar) instead of the guide
 * swallowing it.
 */
object GuideKeyNav {

    enum class Key { UP, DOWN, LEFT, RIGHT }

    /** [timeMs] is always inside the window it was made for (see [clampTime]). */
    data class Cursor(val row: Int, val timeMs: Long)

    /**
     * The cursor the first key press starts from: the playing channel's row (else the top row), at
     * now when now is in the window, else at the window's start (a travelled window).
     */
    fun start(rowCount: Int, playingRow: Int, nowMs: Long, windowStartMs: Long, windowEndMs: Long): Cursor? {
        if (rowCount <= 0) return null
        val row = if (playingRow in 0 until rowCount) playingRow else 0
        return Cursor(row, clampTime(nowMs, windowStartMs, windowEndMs))
    }

    /** Keeps a time inside the window: before it goes to its start, at or after its end to its start too (a new window). */
    fun clampTime(timeMs: Long, windowStartMs: Long, windowEndMs: Long): Long =
        if (timeMs in windowStartMs until windowEndMs) timeMs else windowStartMs

    /**
     * The next cursor for [key], or null when the key leaves the guide (an edge).
     *
     * [programmes] are the cursor row's programmes (null or empty when the row has no guide data).
     */
    fun move(
        cursor: Cursor,
        key: Key,
        rowCount: Int,
        programmes: List<XtreamProgram>?,
        windowStartMs: Long,
        windowEndMs: Long,
    ): Cursor? = when (key) {
        Key.UP -> if (cursor.row > 0) cursor.copy(row = cursor.row - 1) else null
        Key.DOWN -> if (cursor.row < rowCount - 1) cursor.copy(row = cursor.row + 1) else null
        Key.LEFT -> previousStart(cursor.timeMs, programmes, windowStartMs, windowEndMs)?.let { cursor.copy(timeMs = it) }
        Key.RIGHT -> nextStart(cursor.timeMs, programmes, windowStartMs, windowEndMs)?.let { cursor.copy(timeMs = it) }
    }

    /** The programme under [timeMs] in the window, or null (a gap, or a row without guide data). */
    fun programmeAt(programmes: List<XtreamProgram>?, timeMs: Long, windowStartMs: Long, windowEndMs: Long): XtreamProgram? =
        visible(programmes, windowStartMs, windowEndMs).firstOrNull { timeMs >= it.startMs && timeMs < it.endMs }

    /** Programmes that show in the window, in time order; the same set the grid draws. */
    private fun visible(programmes: List<XtreamProgram>?, windowStartMs: Long, windowEndMs: Long): List<XtreamProgram> =
        programmes.orEmpty()
            .filter { it.endMs > windowStartMs && it.startMs < windowEndMs && it.endMs > it.startMs }
            .sortedBy { it.startMs }

    /** Where Left lands: the start of the programme before the one under [timeMs], clipped to the window. */
    private fun previousStart(timeMs: Long, programmes: List<XtreamProgram>?, windowStartMs: Long, windowEndMs: Long): Long? {
        val shown = visible(programmes, windowStartMs, windowEndMs)
        val current = shown.firstOrNull { timeMs >= it.startMs && timeMs < it.endMs }
        val boundary = current?.startMs ?: timeMs
        val previous = shown.lastOrNull { it.startMs < boundary && it.endMs <= boundary } ?: return null
        val target = previous.startMs.coerceAtLeast(windowStartMs)
        return target.takeIf { it < timeMs }
    }

    /** Where Right lands: the start of the next programme after the one under [timeMs], if it is in the window. */
    private fun nextStart(timeMs: Long, programmes: List<XtreamProgram>?, windowStartMs: Long, windowEndMs: Long): Long? {
        val shown = visible(programmes, windowStartMs, windowEndMs)
        val current = shown.firstOrNull { timeMs >= it.startMs && timeMs < it.endMs }
        val boundary = current?.endMs ?: (timeMs + 1)
        val next = shown.firstOrNull { it.startMs >= boundary } ?: return null
        return next.startMs.takeIf { it < windowEndMs }
    }
}
