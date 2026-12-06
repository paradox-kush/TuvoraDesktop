package com.nuvio.app.features.assistant.connection.internal

import com.nuvio.app.features.assistant.connection.api.AuthCrypto
import com.nuvio.app.features.assistant.connection.api.BrowserLauncher
import com.nuvio.app.features.assistant.connection.api.JwsSignatureVerifier
import com.nuvio.app.features.assistant.connection.api.LoopbackCallback
import com.nuvio.app.features.assistant.connection.api.LoopbackListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Locale
import java.util.concurrent.TimeUnit

internal object JvmAuthCrypto : AuthCrypto {
    private val random = SecureRandom()
    override fun secureRandomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)
    override fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}

/** RS256 via the JDK's own provider. */
internal object JvmJwsVerifier : JwsSignatureVerifier {
    override fun verifyRs256(signingInput: ByteArray, signature: ByteArray, modulus: ByteArray, exponent: ByteArray): Boolean = try {
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(1, modulus), BigInteger(1, exponent)))
        Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update(signingInput)
            verify(signature)
        }
    } catch (_: Exception) {
        false
    }
}

/**
 * Opens the authorize URL with the OS (probe lesson: a background `webbrowser` call never opened a tab; the OS
 * `open` did). macOS `open`, Windows `rundll32 url.dll,FileProtocolHandler`, Linux `xdg-open`; AWT
 * `Desktop.browse` only as the last resort. The URL goes as one argv element — no shell, no quoting issues.
 */
internal class DesktopBrowserLauncher(
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val run: (List<String>) -> Boolean = ::runDetached,
) : BrowserLauncher {
    override fun open(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val os = osName.lowercase(Locale.ROOT)
        val command = when {
            os.contains("mac") -> listOf("/usr/bin/open", url)
            os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
            else -> listOf("xdg-open", url)
        }
        if (run(command)) return true
        return runCatching {
            val desktop = Desktop.getDesktop()
            if (!desktop.isSupported(Desktop.Action.BROWSE)) return false
            desktop.browse(URI(url))
            true
        }.getOrDefault(false)
    }

    companion object {
        fun commandFor(osName: String, url: String): List<String> {
            var captured: List<String> = emptyList()
            DesktopBrowserLauncher(osName) { captured = it; true }.open(url)
            return captured
        }

        private fun runDetached(command: List<String>): Boolean = try {
            val p = ProcessBuilder(command).redirectErrorStream(true).start()
            p.outputStream.close()
            // `open`/`xdg-open` return at once; a launcher that is still running after 5 s has handed off fine.
            !p.waitFor(5, TimeUnit.SECONDS) || p.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * The redirect target `http://127.0.0.1:1455/auth/callback`, on a plain [ServerSocket] bound to the loopback
 * address only (no `jdk.httpserver` module needed in the packaged runtime). Other paths (a browser's favicon
 * request) get 404 and the listener keeps waiting; the first callback wins.
 */
internal class DesktopLoopbackListener(
    private val port: Int = Siwc.PORT,
    private val path: String = Siwc.CALLBACK_PATH,
) : LoopbackListener {
    override fun bind(): Result<LoopbackCallback> = runCatching {
        val server = ServerSocket()
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8)
        } catch (e: Exception) {
            runCatching { server.close() }
            throw e
        }
        Bound(server, path)
    }

    private class Bound(private val server: ServerSocket, private val path: String) : LoopbackCallback {
        private val result = CompletableDeferred<Map<String, String>>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        init {
            scope.launch {
                while (isActive && !server.isClosed && !result.isCompleted) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    runCatching { socket.use { handle(it) } }
                }
            }
        }

        private fun handle(socket: Socket) {
            socket.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine().orEmpty()
            while (true) {
                val header = reader.readLine() ?: break
                if (header.isEmpty()) break
            }
            val parts = requestLine.split(' ')
            val target = parts.getOrNull(1).orEmpty()
            val ok = parts.getOrNull(0) == "GET" && target.substringBefore('?') == path
            val out = socket.getOutputStream()
            if (!ok) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            val page = "<!doctype html><meta charset=utf-8><title>Tuvora</title>" +
                "<p style=\"font-family:sans-serif\">You can close this tab and return to Tuvora.</p>"
            val bytes = page.toByteArray(Charsets.UTF_8)
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.write(bytes)
            out.flush()
            result.complete(parseQuery(target.substringAfter('?', "")))
        }

        override suspend fun await(): Map<String, String> = result.await()

        override fun dispose() {
            runCatching { server.close() }
            result.cancel()
            scope.cancel()
        }
    }

    companion object {
        /** First value wins per key, like probe.py's `parse_qs(...)[0]`. */
        fun parseQuery(query: String): Map<String, String> {
            if (query.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val k = URLDecoder.decode(pair.substringBefore('='), Charsets.UTF_8)
                val v = URLDecoder.decode(pair.substringAfter('=', ""), Charsets.UTF_8)
                if (k !in out) out[k] = v
            }
            return out
        }
    }
}
