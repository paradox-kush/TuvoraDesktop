package com.nuvio.app.core.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sync 19: upstream's skeleton formatter used a JDK 19 API; Tuvora desktop runs on JDK 17. */
class DateSkeletonDisplayDesktopTest {
    @Test
    fun aDateAlwaysRendersOnThisRuntime() {
        val text = formatDateSkeleton("2026-12-10", "en-US", "EEEMMMd")
        assertTrue(text.contains("10") && text.contains("Dec"), text)
    }

    @Test
    fun theJdk17FallbackKeepsTheSkeletonFields() {
        assertEquals("EEE, MMM d", fallbackSkeletonPattern("MMMEEEd"))
        assertEquals("M d, y", fallbackSkeletonPattern("yMd"))
    }
}
