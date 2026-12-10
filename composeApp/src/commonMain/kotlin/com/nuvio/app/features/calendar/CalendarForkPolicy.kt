package com.nuvio.app.features.calendar

import com.nuvio.app.core.contracts.OwnSourcePolicy
import com.nuvio.app.features.servers.ServerItemRef

/**
 * Fork guards on upstream's episode calendar (sync 19). Pure, so both are unit-tested without the network.
 *
 * - **Cloud sync is on for signed-in accounts.** Upstream syncs the calendar through `sync_pull_calendar_series` /
 *   `sync_push_calendar_series`; nuvio-backend has them since `20261210130000_calendar_series_sync.sql` (written
 *   from this client contract: NuvioMedia/self-host has no calendar surface). That migration must be live before a
 *   build with [BACKEND_HAS_CALENDAR_RPCS] on ships, or every signed-in refresh fails its pull and re-posts the
 *   pending batch. Builds released before the flip keep it off and never call the RPCs. Same as Mobile and TV.
 *   A push only ever sends ids [mayFetchSchedule] allows ([pushRows]).
 * - **Only add-on titles get an episode schedule fetched.** Own-source ids (IPTV, playlists: [OwnSourcePolicy])
 *   and signed-in media-server items ([ServerItemRef]) never leave the device as a schedule or premiere lookup.
 */
internal object CalendarForkPolicy {
    internal const val BACKEND_HAS_CALENDAR_RPCS = true

    fun syncsWithCloud(hasAccount: Boolean, backendHasRpcs: Boolean = BACKEND_HAS_CALENDAR_RPCS): Boolean =
        hasAccount && backendHasRpcs

    // An IPTV id (`xtream:{account}:…`) holds the server, username or M3U URL. Refused by prefix as well, so the
    // guard does not depend on the IPTV feature having registered its predicate (matches Mobile's CalendarIdPolicy).
    private const val IPTV_PREFIX = "xtream:"

    fun mayFetchSchedule(
        contentId: String?,
        isOwnContentId: (String) -> Boolean = OwnSourcePolicy::isOwnContentId,
        isServerId: (String) -> Boolean = ServerItemRef::isServerId,
    ): Boolean {
        val id = contentId?.trim().orEmpty()
        if (id.isEmpty()) return false
        if (id.startsWith(IPTV_PREFIX, ignoreCase = true)) return false
        return !isServerId(id) && !isOwnContentId(id)
    }
}
