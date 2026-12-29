package de.kilian.applimit.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

data class ObservedWindow(
    val packageName: String?,
    val className: String?,
)

/** Reads only the package and class name of windows, never their content. */
class ForegroundWindowReader(private val service: AccessibilityService) {
    fun activeWindow(): ObservedWindow? = read { service.rootInActiveWindow }

    /**
     * Application windows from the active top window downwards. Each one is read only when the
     * caller gets to it. Picture-in-picture is never included, other background windows only without
     * [activeOnly].
     */
    fun applicationWindows(activeOnly: Boolean): Sequence<ObservedWindow> {
        val windows = try {
            service.windows
        } catch (_: RuntimeException) {
            emptyList()
        }
        return windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .filterNot { it.isInPictureInPictureMode }
            .filter { !activeOnly || it.isActive || it.isFocused }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { it.layer },
            )
            .asSequence()
            .mapNotNull { window -> read { window.root } } +
            sequence { activeWindow()?.let { yield(it) } }
    }

    /** Another app can close its window while it is being read. */
    private fun read(readRoot: () -> AccessibilityNodeInfo?): ObservedWindow? = try {
        readRoot()?.let { ObservedWindow(it.packageName?.toString(), it.className?.toString()) }
    } catch (_: RuntimeException) {
        null
    }
}
