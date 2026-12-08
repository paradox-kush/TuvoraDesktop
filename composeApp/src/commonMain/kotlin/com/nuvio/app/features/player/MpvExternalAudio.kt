package com.nuvio.app.features.player

/**
 * How a split source's separate audio reaches libmpv: a YouTube trailer (or a ytId stream) is a
 * video-only adaptive stream plus its own audio file.
 *
 * The audio rides the `loadfile` itself, as the per-file option `audio-files-append=%n%<url>`,
 * never a follow-up `audio-add`. mpv refuses `audio-add` while a `loadfile replace` is pending:
 * loadfile sets `stop_play` until the new file starts (player/loadfile.c `mp_set_playlist_entry`)
 * and `cmd_track_add` fails while it is set (player/command.c).
 *
 * On Desktop every PlatformPlayerSurface caller (trailer popup, detail/home hero trailers, the
 * hover trailer, and the full player for a ytId stream) dropped the audio URL altogether, so
 * `adaptive_separate` sources played silent. The native bridges now join this option with their
 * own resume `start=` option in the `loadfile` (Linux sets `start` as an option instead).
 *
 * `%n%` is mpv's fixed-length quoting (n = UTF-8 bytes, DOCS/man/mpv.rst): googlevideo URLs carry
 * `,` and `:` that would otherwise split the option list. The 4-argument `loadfile` form needs
 * mpv >= 0.38; the bridges fall back to the pre-0.38 form, then to no extra options.
 * Twin of NuvioMobile's MpvExternalAudio.
 */
internal object MpvExternalAudio {

    /** The `loadfile` per-file option that adds [audioUrl] as an audio track, or null when there is none. */
    fun loadOption(audioUrl: String?): String? {
        val url = audioUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "audio-files-append=%${url.encodeToByteArray().size}%$url"
    }

    /** The `loadfile` options argument (`opt1=v1,opt2=v2`) from the non-null [options], or null when there are none. */
    fun loadOptions(vararg options: String?): String? =
        options.filterNot { it.isNullOrEmpty() }.joinToString(",").ifEmpty { null }
}
