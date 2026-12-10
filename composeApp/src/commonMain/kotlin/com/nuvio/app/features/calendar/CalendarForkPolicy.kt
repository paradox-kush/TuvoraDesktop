package com.nuvio.app.features.calendar

import com.nuvio.app.core.contracts.OwnSourcePolicy
import com.nuvio.app.features.servers.ServerItemRef

/**
 * Fork guards on upstream's episode calendar (sync 19). Pure, so both are unit-tested without the network.
 *
 * - **Cloud sync is off.** Upstream syncs the calendar through `sync_pull_calendar_series` /
 *   `sync_push_calendar_series`, which exist only on Nuvio's cloud, not on the Tuvora backend (`nuvio-backend`
 *   `supabase/`). Calling them would fail on every refresh for every signed-in user, so the calendar stays a
 *   per-device cache until the backend has the RPCs. Flip [BACKEND_HAS_CALENDAR_RPCS] in the same change that
 *   ships the migration.
 * - **Only add-on titles get an episode schedule fetched.** Own-source ids (IPTV, playlists: [OwnSourcePolicy])
 *   and signed-in media-server items ([ServerItemRef]) never leave the device as a schedule or premiere lookup.
 */
internal object CalendarForkPolicy {
    internal const val BACKEND_HAS_CALENDAR_RPCS = false

    fun syncsWithCloud(hasAccount: Boolean, backendHasRpcs: Boolean = BACKEND_HAS_CALENDAR_RPCS): Boolean =
        hasAccount && backendHasRpcs

    fun mayFetchSchedule(contentId: String?): Boolean =
        !contentId.isNullOrBlank() &&
            !ServerItemRef.isServerId(contentId) &&
            !OwnSourcePolicy.isOwnContentId(contentId)
}
