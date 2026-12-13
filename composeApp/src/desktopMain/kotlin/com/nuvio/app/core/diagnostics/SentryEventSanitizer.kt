package com.nuvio.app.core.diagnostics

import io.sentry.SentryEvent
import io.sentry.protocol.OperatingSystem
import java.lang.management.ManagementFactory

internal object SentryEventSanitizer {
    val ignoredIssueText = listOf(
        "Large HTTP payload",
        "File IO on Main Thread",
    )

    /**
     * Coarse facts the plain JVM SDK does not attach: the OS (TUVORA-DESKTOP-1 only became explainable
     * once PostHog showed the PC ran Windows 8.1) and the heap at the moment of the event (an
     * OutOfMemoryError arrives with no stack, TUVORA-DESKTOP-2). No paths, hosts or identifiers.
     */
    internal data class HostFacts(
        val osName: String?,
        val osVersion: String?,
        val heapMaxMb: Long,
        val heapUsedMb: Long,
        /** JVM uptime when the event is sent; dates the memory-pressure snapshot relative to the crash. */
        val uptimeMs: Long? = null,
    ) {
        companion object {
            fun current(): HostFacts {
                val runtime = Runtime.getRuntime()
                return HostFacts(
                    osName = System.getProperty("os.name"),
                    osVersion = System.getProperty("os.version"),
                    heapMaxMb = runtime.maxMemory() / MIB,
                    heapUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / MIB,
                    uptimeMs = runCatching { ManagementFactory.getRuntimeMXBean().uptime }.getOrNull(),
                )
            }
        }
    }

    const val HEAP_CONTEXT = "jvm_heap"
    private const val MIB = 1024L * 1024L

    /**
     * [memoryPressure] is the latest snapshot of what filled the heap. It is normally already on the scope; an
     * OutOfMemoryError gets it here too, whatever its age, so the crash names the cause even when the scope that
     * held it was rebuilt (crash reports turned off and on).
     */
    fun sanitize(
        event: SentryEvent,
        host: HostFacts = HostFacts.current(),
        memoryPressure: MemoryPressureSnapshot? = MemoryPressureMonitor.latest,
    ): SentryEvent? {
        event.request = null
        event.user = null
        event.serverName = null
        if (shouldDrop(event)) return null
        val contexts = event.contexts
        if (contexts.operatingSystem == null) {
            contexts.setOperatingSystem(
                OperatingSystem().apply {
                    name = host.osName
                    version = host.osVersion
                },
            )
        }
        contexts.put(HEAP_CONTEXT, mapOf("max_mb" to host.heapMaxMb, "used_mb" to host.heapUsedMb))
        if (memoryPressure != null && isOutOfMemory(event)) {
            val context = memoryPressure.toContext().toMutableMap()
            host.uptimeMs?.let { now -> context["age_at_report_s"] = ((now - memoryPressure.uptimeMs) / 1000).coerceAtLeast(0) }
            contexts.put(MemoryPressureSnapshot.CONTEXT, context)
        }
        return event
    }

    private fun isOutOfMemory(event: SentryEvent): Boolean =
        event.exceptions.orEmpty().any { it.type == "OutOfMemoryError" } ||
            generateSequence(event.throwable) { it.cause }.take(16).any { it is OutOfMemoryError }

    private fun shouldDrop(event: SentryEvent): Boolean =
        eventText(event).any { text ->
            ignoredIssueText.any { ignored ->
                text.contains(ignored, ignoreCase = true)
            }
        }

    private fun eventText(event: SentryEvent): List<String> {
        val values = mutableListOf<String>()
        event.message?.formatted?.let(values::add)
        event.message?.message?.let(values::add)
        event.logger?.let(values::add)
        event.transaction?.let(values::add)
        event.exceptions?.forEach { exception ->
            exception.type?.let(values::add)
            exception.value?.let(values::add)
        }
        return values
    }
}
