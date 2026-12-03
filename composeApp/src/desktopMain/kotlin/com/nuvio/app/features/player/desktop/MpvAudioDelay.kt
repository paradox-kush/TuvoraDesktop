package com.nuvio.app.features.player.desktop

import kotlin.math.abs

/**
 * libmpv's `audio-delay` value for [delayMs]: seconds with a dot, never the JVM locale's decimal comma
 * (a German Windows would otherwise send "0,250", which mpv rejects and the delay silently stays 0).
 */
internal fun mpvAudioDelaySeconds(delayMs: Int): String {
    val sign = if (delayMs < 0) "-" else ""
    val a = abs(delayMs)
    return "$sign${a / 1000}.${(a % 1000).toString().padStart(3, '0')}"
}
