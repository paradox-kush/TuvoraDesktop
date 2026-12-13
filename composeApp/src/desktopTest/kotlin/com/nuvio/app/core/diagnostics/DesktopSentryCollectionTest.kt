package com.nuvio.app.core.diagnostics

import io.sentry.SentryOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Pins what desktop Sentry may collect, so an upstream merge cannot quietly widen it. */
class DesktopSentryCollectionTest {
    private fun configured(): SentryOptions = SentryOptions().also { options ->
        SentryInitializer.configureOptions(
            options = options,
            dsn = "https://public@example.invalid/1",
            metadata = desktopSentryMetadata(
                osName = "Linux",
                osArchitecture = "amd64",
                versionName = "1.0.0",
                versionCode = 1,
            ),
        )
    }

    @Test
    fun sendsNoUserDataOrIp() {
        val options = configured()

        assertFalse(options.isSendDefaultPii, "default PII must stay off")
        assertEquals(false, options.dataCollection.userInfo, "user info and connection IP must not be collected")
        assertFalse(options.isAttachServerName, "the machine's host name must not be sent")
    }

    @Test
    fun reportsErrorsOnlyWithNoTracing() {
        val options = configured()

        assertEquals(0.0, options.tracesSampleRate, "tracing would spend the error quota")
    }

    // Sentry 8 on the JVM defaults to one forked scope per thread: a context or breadcrumb added on one thread
    // never reached an OutOfMemoryError reported on another (TUVORA-DESKTOP-2). A desktop app has one user.
    @Test
    fun scopeIsSharedByEveryThread() {
        assertEquals(true, configured().isGlobalHubMode, "breadcrumbs and contexts must reach crashes on any thread")
    }
}
