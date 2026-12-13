package com.nuvio.app.core.diagnostics

import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class SentryEventSanitizerTest {
    @Test
    fun removesPersonalAndRequestData() {
        val event = SentryEvent().apply {
            request = Request().apply { url = "https://example.com/private" }
            user = User().apply { email = "person@example.com" }
            serverName = "private-computer"
        }

        assertSame(event, SentryEventSanitizer.sanitize(event))
        assertNull(event.request)
        assertNull(event.user)
        assertNull(event.serverName)
    }

    @Test
    fun dropsIgnoredIssueMessages() {
        val event = SentryEvent().apply {
            message = Message().apply { formatted = "File IO on Main Thread" }
        }

        assertNull(SentryEventSanitizer.sanitize(event))
    }

    // TUVORA-DESKTOP-1/-2 arrived with no OS and no heap figures; both were needed to explain them.
    @Test
    fun attachesOperatingSystemAndHeapFacts() {
        val event = SentryEvent()
        val host = SentryEventSanitizer.HostFacts(
            osName = "Windows 8.1",
            osVersion = "6.3",
            heapMaxMb = 1024,
            heapUsedMb = 1019,
        )

        assertSame(event, SentryEventSanitizer.sanitize(event, host))
        assertEquals("Windows 8.1", event.contexts.operatingSystem?.name)
        assertEquals("6.3", event.contexts.operatingSystem?.version)
        assertEquals(
            mapOf("max_mb" to 1024L, "used_mb" to 1019L),
            event.contexts[SentryEventSanitizer.HEAP_CONTEXT],
        )
    }

    private val pressure = MemoryPressureSnapshot(
        sequence = 1,
        poolName = "G1 Old Gen",
        poolUsedAfterGcBytes = 900L * 1024 * 1024,
        poolMaxBytes = 1024L * 1024 * 1024,
        heapUsedBytes = 950L * 1024 * 1024,
        heapMaxBytes = 1024L * 1024 * 1024,
        uptimeMs = 60_000,
        histogram = ClassHistogram(listOf(HistogramRow("byte[]", 10, 400L * 1024 * 1024)), 10, 400L * 1024 * 1024),
        histogramStatus = "ok",
    )

    // TUVORA-DESKTOP-2: the OOM report must carry the last snapshot, even one older than the throttle window,
    // and even when the scope that held it was rebuilt (crash reports turned off and on again).
    @Test
    fun outOfMemoryReportCarriesTheLatestMemoryPressureSnapshot() {
        val event = SentryEvent(OutOfMemoryError("Java heap space"))
        val host = SentryEventSanitizer.HostFacts("Linux", "6.1", 1024, 1020, uptimeMs = 600_000)

        SentryEventSanitizer.sanitize(event, host, memoryPressure = pressure)

        @Suppress("UNCHECKED_CAST")
        val context = event.contexts[MemoryPressureSnapshot.CONTEXT] as Map<String, Any>
        assertEquals("G1 Old Gen", context["pool"])
        assertEquals(540L, context["age_at_report_s"], "how long before the OOM the snapshot was taken")
    }

    @Test
    fun otherEventsAreNotGivenASnapshotByTheSanitizer() {
        val event = SentryEvent(IllegalStateException("boom"))

        SentryEventSanitizer.sanitize(event, SentryEventSanitizer.HostFacts("Linux", "6.1", 1024, 100), pressure)

        assertNull(event.contexts[MemoryPressureSnapshot.CONTEXT])
    }

    @Test
    fun outOfMemoryWithoutAnySnapshotIsLeftAlone() {
        val event = SentryEvent(OutOfMemoryError("Java heap space"))

        SentryEventSanitizer.sanitize(event, SentryEventSanitizer.HostFacts("Linux", "6.1", 1024, 1020), null)

        assertNull(event.contexts[MemoryPressureSnapshot.CONTEXT])
    }
}
