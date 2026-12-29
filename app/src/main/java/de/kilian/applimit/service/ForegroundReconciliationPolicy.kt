package de.kilian.applimit.service

import de.kilian.applimit.service.ForegroundPackageClassifier.Action

/** Corrects a stale foreground app from the list of accessibility windows. */
object ForegroundReconciliationPolicy {
    data class Candidate(
        val packageName: String?,
        val action: Action,
        val reason: String,
    )

    data class Correction(
        /** The app to track from now on, or null to clear the foreground. */
        val packageName: String?,
        val observedPackage: String?,
        val reason: String,
    ) {
        /** Label in the raw-event log. */
        val action: String get() = if (packageName == null) "CLEAR" else "TRACK"
    }

    /**
     * Candidates are ordered from the active top window downwards. Ignored overlays do not
     * prove that the tracked app left the foreground, so the first decisive window below them
     * wins. Returns null if nothing changes. A null [currentPackage] means that no app is in the
     * foreground.
     */
    fun resolve(currentPackage: String?, candidates: Iterable<Candidate>): Correction? {
        val decisive = candidates.firstOrNull { it.action != Action.IGNORE_OVERLAY } ?: return null
        val tracked = decisive.packageName.takeIf { decisive.action == Action.TRACK }
        if (tracked == currentPackage) return null
        return Correction(tracked, decisive.packageName, decisive.reason)
    }
}
