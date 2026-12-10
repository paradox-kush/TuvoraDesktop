package com.nuvio.app.features.player

/**
 * Fork guard on upstream 8246e4d6d ("Play anyway without audio"). The engine flags an end-of-file that followed any
 * error-level audio decoder/output log line, which is far broader than the case the action exists for: a ClearKey
 * stream whose audio key is missing. Pure, so it is unit-tested without a player.
 *
 * - **An audio failure needs a ClearKey source.** Without ClearKey options the flag is noise (a passing `ao` error on
 *   a stream that failed for another reason), so the end is an ordinary playback error: no "audio unavailable" hint,
 *   and the 403/428 User-Agent retry still runs.
 * - **Never offered for a single-use link or any IPTV source.** "Play without audio" re-opens the URL; a single-use
 *   link (Stalker/Xtream live) is spent by the first open, and IPTV panels have no ClearKey audio to skip.
 */
internal object AudioOnlyFallbackPolicy {

    /** Whether an engine-reported audio error is treated as an audio (DRM) failure. */
    fun isAudioFailure(audioErrorReported: Boolean, clearKeyOptions: String?): Boolean =
        audioErrorReported && !clearKeyOptions.isNullOrBlank()

    /** Whether the error offers "Play without audio" (and says the audio is unavailable). */
    fun offerPlayWithoutAudio(
        audioErrorReported: Boolean,
        clearKeyOptions: String?,
        singleUseLink: Boolean,
        iptvSource: Boolean,
    ): Boolean =
        isAudioFailure(audioErrorReported, clearKeyOptions) && !singleUseLink && !iptvSource
}
