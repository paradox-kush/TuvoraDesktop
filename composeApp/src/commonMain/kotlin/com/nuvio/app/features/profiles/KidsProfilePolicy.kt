package com.nuvio.app.features.profiles

/**
 * Who may change a profile's kids marker ([NuvioProfile.isKids]).
 *
 * Owner decision 2026-12-06 (design D52): the Tuvora Assistant is unavailable on kids profiles. The
 * marker would be pointless if the kid could switch it off from their own profile, so changing it
 * needs an adult profile to be active. The marker does not filter content.
 */
object KidsProfilePolicy {
    /** False while a kids profile is the active one; true otherwise (including no active profile). */
    fun canChangeKidsFlag(active: NuvioProfile?): Boolean = active?.isKids != true

    /**
     * The flag to save: [requested] when [active] may change it, otherwise [current] unchanged.
     * Applied at the repository seam so the gate holds even if a UI forgets to disable its switch.
     */
    fun resolveKidsFlag(active: NuvioProfile?, current: Boolean, requested: Boolean): Boolean =
        if (canChangeKidsFlag(active)) requested else current
}
