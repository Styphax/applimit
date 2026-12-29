package de.kilian.applimit.domain

data class DeviceStateSnapshot(
    val isInteractive: Boolean,
    val isKeyguardLocked: Boolean,
) {
    /** Read live for every event, because USER_PRESENT may never arrive (docs/case-study-1-keyguard.md). */
    val isAvailable: Boolean get() = isInteractive && !isKeyguardLocked
}
