package com.nuvio.app.features.notifications

import com.nuvio.app.core.storage.DesktopStorage

/**
 * Desktop delivery is in-app only, like episode alerts here (EpisodeReleaseNotificationPlatform.desktop): no OS
 * notification is scheduled, and this actual does not pretend otherwise. The reminder is the in-app card
 * ([ProgrammeReminderCardHost], over every screen while Tuvora is open). A tray/OS notification is a later,
 * separately verified step (it needs per-OS work on macOS, Windows and Linux and only fires while the app runs).
 */
internal actual object ProgrammeReminderPlatform {
    private val store = DesktopStorage.store("tuvora_programme_reminders")

    actual val deliversOsNotifications: Boolean = false

    actual fun loadState(key: String): String? = store.getString(key)

    actual fun saveState(key: String, value: String) {
        store.putString(key, value)
    }

    actual suspend fun replaceScheduled(notifications: List<ProgrammeReminderNotification>) = Unit
}
