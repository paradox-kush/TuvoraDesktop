package com.nuvio.app.features.assistant.connection.api

import com.nuvio.app.features.assistant.connection.internal.ConnectionPlatform
import com.nuvio.app.features.assistant.connection.internal.DefaultChatGptConnection
import com.nuvio.app.features.assistant.connection.internal.DesktopBrowserLauncher
import com.nuvio.app.features.assistant.connection.internal.DesktopChatGptCredentialStore
import com.nuvio.app.features.assistant.connection.internal.DesktopLoopbackListener
import com.nuvio.app.features.assistant.connection.internal.DesktopSiwcInstallStore
import com.nuvio.app.features.assistant.connection.internal.JvmAuthCrypto
import com.nuvio.app.features.assistant.connection.internal.JvmJwsVerifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.nio.file.Path

/**
 * Builds the Desktop ChatGPT connection. Called once from the composition root (C2 wires it); [dataDir] is the
 * app data dir (`DesktopStorage.rootDir`), passed in so this feature names no foreign global.
 *
 * The HTTP client has NO client-wide or engine-wide request timeout (CIO's default 15 s would cut long answers):
 * each text call sets its own 60 s limit through [HttpTimeout], and the stream is bounded by its 25 s stall deadline.
 */
fun createDesktopChatGptConnection(dataDir: Path): ChatGptConnection {
    val http = HttpClient(CIO) {
        engine { requestTimeout = 0 }
        install(HttpTimeout) { connectTimeoutMillis = 30_000 }
        expectSuccess = false
        followRedirects = false
    }
    return DefaultChatGptConnection(
        ConnectionPlatform(
            http = http,
            credentials = DesktopChatGptCredentialStore.forThisMachine(dataDir),
            install = DesktopSiwcInstallStore(dataDir.resolve("assistant-install.json")),
            crypto = JvmAuthCrypto,
            jws = JvmJwsVerifier,
            browser = DesktopBrowserLauncher(),
            loopback = DesktopLoopbackListener(),
            nowEpochSeconds = { System.currentTimeMillis() / 1000 },
        ),
    )
}
