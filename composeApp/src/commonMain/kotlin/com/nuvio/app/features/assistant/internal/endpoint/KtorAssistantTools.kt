package com.nuvio.app.features.assistant.internal.endpoint

import com.nuvio.app.features.assistant.api.AssistantToolsPort
import com.nuvio.app.features.assistant.api.ToolCallResponse
import com.nuvio.app.features.assistant.api.ToolManifest
import com.nuvio.app.features.assistant.api.ToolsError
import com.nuvio.app.features.assistant.api.ToolsResult
import com.nuvio.app.features.assistant.api.TuvoraSessionPort
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException

/**
 * `/api/assistant/tools` over Ktor. Every call carries its own 60 s whole-call limit (text requests, per the
 * bounded-load rule; never client-wide). A 401 refreshes the Tuvora session once and retries once. The manifest is
 * cached for the process (the server says `max-age=3600`; it changes only with a nuvio-web deploy).
 */
internal class KtorAssistantTools(
    private val http: HttpClient,
    private val session: TuvoraSessionPort,
    private val callTimeoutMillis: Long = 60_000,
) : AssistantToolsPort {
    private var cachedManifest: ToolManifest? = null

    override suspend fun manifest(): ToolsResult<ToolManifest> {
        cachedManifest?.let { return ToolsResult.Ok(it) }
        return authed { token ->
            http.get(url()) {
                header(HttpHeaders.Authorization, "Bearer $token")
                limit()
            }
        }.then { status, body, retryAfter ->
            if (status != 200) return@then ToolsResult.Err(ToolsWire.httpError(status, body, retryAfter))
            ToolsWire.manifest(body)?.let { cachedManifest = it; ToolsResult.Ok(it) }
                ?: ToolsResult.Err(ToolsError.Unavailable(status))
        }
    }

    override suspend fun call(tool: String, argumentsJson: String, confirm: String?): ToolsResult<ToolCallResponse> {
        val body = ToolsWire.requestBody(tool, argumentsJson, confirm)
        return authed { token ->
            http.post(url()) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(body)
                limit()
            }
        }.then { status, text, retryAfter ->
            if (status != 200) return@then ToolsResult.Err(ToolsWire.httpError(status, text, retryAfter))
            ToolsWire.callResponse(text)?.let { ToolsResult.Ok(it) } ?: ToolsResult.Err(ToolsError.Unavailable(status))
        }
    }

    private fun url() = session.webBaseUrl().trimEnd('/') + "/api/assistant/tools"

    private fun io.ktor.client.request.HttpRequestBuilder.limit() {
        if (http.pluginOrNull(HttpTimeout) != null) timeout { requestTimeoutMillis = callTimeoutMillis }
    }

    private class Raw(val status: Int, val body: String, val retryAfter: String?)

    private sealed interface Sent {
        data class Done(val raw: Raw) : Sent
        data class Failed(val error: ToolsError) : Sent
    }

    private suspend fun authed(send: suspend (String) -> HttpResponse): Sent {
        val token = session.accessToken() ?: return Sent.Failed(ToolsError.NotSignedInToTuvora)
        val first = attempt(token, send)
        if (first !is Sent.Done || first.raw.status != 401) return first
        // One refresh, one retry; a second 401 is "not signed in to Tuvora".
        if (!session.refresh()) return first
        val fresh = session.accessToken() ?: return first
        return attempt(fresh, send)
    }

    private suspend fun attempt(token: String, send: suspend (String) -> HttpResponse): Sent = try {
        val response = send(token)
        Sent.Done(Raw(response.status.value, response.bodyAsText(), response.headers[HttpHeaders.RetryAfter]))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        Sent.Failed(ToolsError.Network)
    }

    private inline fun <T> Sent.then(block: (Int, String, String?) -> ToolsResult<T>): ToolsResult<T> = when (this) {
        is Sent.Failed -> ToolsResult.Err(error)
        is Sent.Done -> block(raw.status, raw.body, raw.retryAfter)
    }
}
