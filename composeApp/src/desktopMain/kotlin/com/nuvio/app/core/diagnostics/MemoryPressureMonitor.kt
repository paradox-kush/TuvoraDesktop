package com.nuvio.app.core.diagnostics

import io.sentry.Breadcrumb
import io.sentry.ScopeType
import io.sentry.Sentry
import io.sentry.SentryLevel
import java.lang.management.ManagementFactory
import java.lang.management.MemoryNotificationInfo
import java.lang.management.MemoryPoolMXBean
import java.lang.management.MemoryType
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.management.InstanceNotFoundException
import javax.management.MBeanException
import javax.management.Notification
import javax.management.NotificationEmitter
import javax.management.NotificationListener
import javax.management.ObjectName
import javax.management.ReflectionException
import javax.management.openmbean.CompositeData

/**
 * Names what fills the heap before an OutOfMemoryError (TUVORA-DESKTOP-2 arrived with no useful stack: the
 * allocation that fails is whichever came last, not what holds the memory).
 *
 * A collection-usage threshold at [MemoryPressurePolicy.THRESHOLD_FRACTION] of the old generation fires when the
 * heap stays that full AFTER a GC. Then, on its own daemon thread (never the AWT thread, never the JMX notification
 * thread), it takes a class histogram through the HotSpot DiagnosticCommand MBean and puts the top classes in the
 * Sentry scope as the `memory_pressure` context plus a `memory` breadcrumb, so they ride on the OOM report.
 *
 * `GC.class_histogram` forces a full GC (stop-the-world) before counting, hence [MemoryPressureThrottle]: once per
 * 10 minutes, three per run. Where the MBean or its `gcClassHistogram` operation is missing (a runtime jlinked
 * without `jdk.management` or `jdk.jfr`), the snapshot keeps the heap numbers and says `unavailable`.
 *
 * Installed only while crash reports are on (SentryInitializer drives [install] / [uninstall]).
 */
internal object MemoryPressureMonitor {
    /** The most recent snapshot of this run; the sanitizer adds it to an OutOfMemoryError report whatever its age. */
    @Volatile
    var latest: MemoryPressureSnapshot? = null
        private set

    private val throttle = MemoryPressureThrottle()
    private val capturing = AtomicBoolean(false)
    private val sequence = AtomicInteger(0)

    private class Installation(
        val pool: MemoryPoolMXBean,
        val emitter: NotificationEmitter,
        val listener: NotificationListener,
    )

    private var installation: Installation? = null

    @Synchronized
    fun install() {
        if (installation != null) return
        runCatching {
            val beans = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP && it.isValid }
            val chosen = MemoryPressurePolicy.choosePool(
                beans.map { bean ->
                    MemoryPressurePolicy.HeapPool(
                        name = bean.name,
                        maxBytes = bean.usage?.max ?: -1L,
                        supportsCollectionThreshold = bean.isCollectionUsageThresholdSupported,
                    )
                },
            ) ?: return
            val pool = beans.first { it.name == chosen.name }
            val threshold = MemoryPressurePolicy.thresholdBytes(chosen.maxBytes)
            if (threshold <= 0) return
            val emitter = ManagementFactory.getMemoryMXBean() as? NotificationEmitter ?: return
            val listener = NotificationListener { notification, _ -> onNotification(notification, pool) }
            emitter.addNotificationListener(listener, null, null)
            pool.collectionUsageThreshold = threshold
            installation = Installation(pool, emitter, listener)
        }
    }

    @Synchronized
    fun uninstall() {
        val current = installation ?: return
        installation = null
        runCatching { current.emitter.removeNotificationListener(current.listener) }
        // 0 disables the threshold.
        runCatching { current.pool.collectionUsageThreshold = 0 }
    }

    private fun onNotification(notification: Notification, pool: MemoryPoolMXBean) {
        if (notification.type != MemoryNotificationInfo.MEMORY_COLLECTION_THRESHOLD_EXCEEDED) return
        val info = (notification.userData as? CompositeData)?.let { runCatching { MemoryNotificationInfo.from(it) }.getOrNull() }
        if (info != null && info.poolName != pool.name) return
        if (!capturing.compareAndSet(false, true)) return
        if (!throttle.tryAcquire(System.nanoTime() / 1_000_000)) {
            capturing.set(false)
            return
        }
        runCatching {
            Thread(
                {
                    try {
                        capture(pool)
                    } catch (_: Throwable) {
                        // Diagnostics must never take the app down; the OOM report still carries the heap numbers.
                    } finally {
                        capturing.set(false)
                    }
                },
                "MemoryPressureSnapshot",
            ).apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }.start()
        }.onFailure { capturing.set(false) }
    }

    private fun capture(pool: MemoryPoolMXBean) {
        val afterGc = pool.collectionUsage
        val histogramText = classHistogramText()
        val heap = ManagementFactory.getMemoryMXBean().heapMemoryUsage
        val snapshot = MemoryPressureSnapshot(
            sequence = sequence.incrementAndGet(),
            poolName = pool.name,
            poolUsedAfterGcBytes = afterGc?.used ?: 0L,
            poolMaxBytes = afterGc?.max?.takeIf { it > 0 } ?: pool.usage?.max ?: -1L,
            heapUsedBytes = heap.used,
            heapMaxBytes = heap.max,
            uptimeMs = ManagementFactory.getRuntimeMXBean().uptime,
            histogram = histogramText.getOrNull()?.let { ClassHistogramParser.parse(it) },
            histogramStatus = histogramText.fold(
                onSuccess = { MemoryPressureSnapshot.STATUS_OK },
                onFailure = { error ->
                    if (error.isUnavailable()) MemoryPressureSnapshot.STATUS_UNAVAILABLE
                    else MemoryPressureSnapshot.failedStatus(error)
                },
            ),
        )
        latest = snapshot
        publish(snapshot)
    }

    /**
     * `GC.class_histogram` through `com.sun.management:type=DiagnosticCommand` (module `jdk.management`): operation
     * `gcClassHistogram`, one `String[]` parameter (the dcmd options; none = live objects only, after a full GC),
     * returns the table as a String. Verified on Temurin 17.0.19 and 21.0.12.
     */
    private fun classHistogramText(): Result<String> = try {
        val result = ManagementFactory.getPlatformMBeanServer().invoke(
            ObjectName(DIAGNOSTIC_COMMAND_MBEAN),
            HISTOGRAM_OPERATION,
            arrayOf<Any>(emptyArray<String>()),
            arrayOf(Array<String>::class.java.name),
        )
        (result as? String)?.let { Result.success(it) } ?: Result.failure(IllegalStateException())
    } catch (error: Throwable) {
        // Also an OutOfMemoryError while building the text: our own allocation, not the app's; degrade.
        Result.failure(error)
    }

    private fun Throwable.isUnavailable(): Boolean =
        this is InstanceNotFoundException || this is ReflectionException ||
            (this is MBeanException && cause is NoSuchMethodException)

    private fun publish(snapshot: MemoryPressureSnapshot) {
        if (!Sentry.isEnabled()) return
        runCatching {
            // GLOBAL: shared by every thread whatever the hub mode, so an OOM on the AWT thread or a worker sees it.
            Sentry.configureScope(ScopeType.GLOBAL) { scope ->
                scope.setContexts(MemoryPressureSnapshot.CONTEXT, snapshot.toContext())
                scope.addBreadcrumb(
                    Breadcrumb(snapshot.breadcrumbMessage()).apply {
                        category = MemoryPressureSnapshot.BREADCRUMB_CATEGORY
                        level = SentryLevel.WARNING
                    },
                )
            }
        }
    }

    private const val DIAGNOSTIC_COMMAND_MBEAN = "com.sun.management:type=DiagnosticCommand"
    private const val HISTOGRAM_OPERATION = "gcClassHistogram"
}
