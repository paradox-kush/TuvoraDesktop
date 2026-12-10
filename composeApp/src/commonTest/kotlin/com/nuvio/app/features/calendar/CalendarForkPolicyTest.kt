package com.nuvio.app.features.calendar

import com.nuvio.app.core.contracts.OwnSourcePolicy
import com.nuvio.app.features.library.LibraryItem
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Sync 19 fork guards on upstream's episode calendar: cloud sync only for allowed ids, no schedule lookups for own/server ids. */
class CalendarForkPolicyTest {

    @BeforeTest
    fun registerOwnSource() {
        // A process-wide registry: register once, a later test re-registering the same name is a no-op.
        runCatching { OwnSourcePolicy.registerContentIdPredicate("test-calendar-iptv") { it.startsWith("xtream:") } }
    }

    @Test
    fun cloudSyncIsOnForSignedInAccountsOnly() {
        // nuvio-backend 20261210130000_calendar_series_sync.sql ships the RPCs.
        assertTrue(CalendarForkPolicy.BACKEND_HAS_CALENDAR_RPCS)
        assertTrue(CalendarForkPolicy.syncsWithCloud(hasAccount = true))
        assertFalse(CalendarForkPolicy.syncsWithCloud(hasAccount = false))
        // The switch still turns it off whole (a build released before the backend had the RPCs).
        assertFalse(CalendarForkPolicy.syncsWithCloud(hasAccount = true, backendHasRpcs = false))
    }

    @Test
    fun pushSendsOnlyPendingSeriesWhoseIdsMaySync() {
        val snapshot = CalendarSnapshot(
            series = listOf(
                calendarSeries("tt0944947"),
                calendarSeries("xtream:http://panel.example:8080|user:series:42"),
                calendarSeries("XTREAM:acct:series:1"),
                calendarSeries("srv1:jellyfin:42"),
                calendarSeries("tmdb:1399"),
            ),
            pending = setOf(
                "tt0944947",
                "xtream:http://panel.example:8080|user:series:42",
                "XTREAM:acct:series:1",
                "srv1:jellyfin:42",
            ),
        )

        assertEquals(listOf("tt0944947"), snapshot.pushRows().map { it.contentId })
    }

    private fun calendarSeries(id: String) = CalendarSeries(
        contentId = id,
        contentType = "series",
        fetchedAt = 1L,
        nextRefreshAt = 2L,
    )

    @Test
    fun ownSourceAndMediaServerIdsAreNeverLookedUp() {
        assertTrue(CalendarForkPolicy.mayFetchSchedule("tt0903747"))
        assertFalse(CalendarForkPolicy.mayFetchSchedule("xtream:abc:series:12"))
        assertFalse(CalendarForkPolicy.mayFetchSchedule("srv1:jellyfin:42"))
        assertFalse(CalendarForkPolicy.mayFetchSchedule(""))
        assertFalse(CalendarForkPolicy.mayFetchSchedule(null))
    }

    @Test
    fun iptvIdsAreRefusedEvenWithoutTheOwnSourceRegistry() {
        val none: (String) -> Boolean = { false }
        assertFalse(CalendarForkPolicy.mayFetchSchedule("xtream:http://panel.example:8080|user:series:42", none, none))
        assertFalse(CalendarForkPolicy.mayFetchSchedule("XTREAM:acct:series:1", none, none))
        assertFalse(CalendarForkPolicy.mayFetchSchedule("  xtream:acct:series:1", none, none))
        assertTrue(CalendarForkPolicy.mayFetchSchedule("tmdb:1399", none, none))
        assertFalse(CalendarForkPolicy.mayFetchSchedule("   ", none, none))
    }

    @Test
    fun calendarTargetsLeaveOutOwnSourceAndServerSeries() {
        val targets = calendarTargets(
            library = listOf(series("tt1"), series("xtream:abc:series:12"), series("srv1:plex:9")),
            progress = emptyList(),
            nowMs = 1_800_000_000_000L,
        )
        assertEquals(listOf("tt1"), targets.map { it.contentId })
    }

    @Test
    fun premiereCandidatesLeaveOutOwnSourceAndServerSeries() {
        val candidates = calendarPremiereCandidates(
            library = listOf(series("tt1"), series("xtream:abc:series:12"), series("srv1:plex:9")),
            progressContentIds = emptySet(),
            progressSeriesIds = emptySet(),
            watchedContentIds = emptySet(),
            siblings = emptyMap(),
            isDropped = { false },
            currentYear = 2026,
        )
        assertEquals(listOf("tt1"), candidates.map { it.contentId })
    }

    private fun series(id: String) = LibraryItem(id = id, type = "series", name = id, savedAtEpochMs = 1L)
}
