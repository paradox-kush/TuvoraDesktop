package com.nuvio.app.features.trakt

import com.nuvio.app.core.sync.AppVisibility
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * The automatic Trakt refresh clock (Tuvora recurring-network rule 2: lifecycle-bound). The activity refresh used
 * to tick every [intervalMs] for as long as the process lived, so an app left in the background kept calling
 * Trakt. Here a tick only fires while the app is in the foreground (on desktop: a Tuvora window is active, see
 * AppForegroundMonitor.desktop): going to the background cancels the pending wait, and each return to the
 * foreground starts a fresh interval (the refresh itself still checks `last_activities` first and skips when
 * nothing changed). Twin of NuvioMobile's `traktAutomaticRefreshTicks` (TraktRefreshPolicy.kt).
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun Flow<AppVisibility>.traktAutomaticRefreshTicks(
    intervalMs: Long,
): Flow<Unit> = distinctUntilChanged().flatMapLatest { visibility ->
    if (visibility != AppVisibility.Foreground) {
        emptyFlow()
    } else {
        flow {
            while (true) {
                delay(intervalMs)
                emit(Unit)
            }
        }
    }
}
