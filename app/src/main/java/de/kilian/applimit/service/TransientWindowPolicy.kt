package de.kilian.applimit.service

/** Samsung Wallet reports a transient overlay that must not count as an app (docs/case-study-2-foreground-events.md). */
object TransientWindowPolicy {
    fun isOverlay(packageName: String, className: String?): Boolean =
        packageName == SAMSUNG_WALLET_PACKAGE && className == TRANSIENT_WALLET_WINDOW_CLASS

    private const val SAMSUNG_WALLET_PACKAGE = "com.samsung.android.spay"
    private const val TRANSIENT_WALLET_WINDOW_CLASS = "android.widget.FrameLayout"
}
