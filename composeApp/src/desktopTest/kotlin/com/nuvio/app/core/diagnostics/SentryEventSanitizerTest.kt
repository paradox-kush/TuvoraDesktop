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
}
