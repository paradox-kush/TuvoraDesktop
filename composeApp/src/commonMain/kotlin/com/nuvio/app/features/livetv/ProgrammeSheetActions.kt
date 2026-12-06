package com.nuvio.app.features.livetv

import com.nuvio.app.features.notifications.ProgrammeReminderPolicy

/**
 * What the programme sheet offers beside the play buttons (DR-42): Remind me sits next to Record, and only for a
 * programme that has not started (the same rule the guide search uses). Pure, so it tests without Compose.
 */
internal object ProgrammeSheetActions {
    enum class Action { RECORD, REMIND }

    /** [canRecord]: the sheet has a recordings section that currently offers Record. */
    fun actions(startMs: Long, nowMs: Long, canRecord: Boolean): List<Action> = buildList {
        if (canRecord) add(Action.RECORD)
        if (ProgrammeReminderPolicy.canRemind(startMs, nowMs)) add(Action.REMIND)
    }

    enum class RemindPlacement { BESIDE_RECORD, ALONE, NONE }

    /**
     * Where Remind me goes: any programme that has not started gets it, whatever the Record offer is (a saved
     * recording, a clash, "not recordable" still leave a reminder worth setting). Beside Record when that button
     * is on screen, on its own row otherwise.
     */
    fun remindPlacement(startMs: Long, nowMs: Long, recordButtonShown: Boolean): RemindPlacement = when {
        !ProgrammeReminderPolicy.canRemind(startMs, nowMs) -> RemindPlacement.NONE
        recordButtonShown -> RemindPlacement.BESIDE_RECORD
        else -> RemindPlacement.ALONE
    }
}
