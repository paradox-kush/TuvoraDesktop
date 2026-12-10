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
}
