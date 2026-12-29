package de.kilian.applimit.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.CountDownTimer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import de.kilian.applimit.domain.EnforcementEvaluator.GrantVariant

/**
 * Owns the two accessibility overlays used by enforcement. [context] must be the running
 * accessibility service: Android ties these windows to it, so they need no extra permission.
 */
class EnforcementOverlayController(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var countdownView: TextView? = null
    private var blockView: View? = null
    private var frictionCountdown: CountDownTimer? = null

    fun showMinuteCountdown(seconds: Int, label: String) {
        countdownView?.let { existing ->
            existing.text = "$label · ${seconds}s"
            return
        }

        val view = TextView(context).apply {
            text = "$label · ${seconds}s"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBackground(Color.rgb(0, 79, 70), dp(18).toFloat())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = dp(8)
        }
        if (addViewSafely(view, params)) countdownView = view
    }

    fun showFrictionBlock(
        title: String,
        reason: String,
        confirmationLabel: (GrantVariant) -> String,
        onConfirm: (GrantVariant) -> Unit,
        onAbort: () -> Unit,
    ): Boolean {
        dismissMinuteCountdown()
        dismissBlock()

        val waitSeconds = FRICTION_WAIT_MILLIS / 1_000L
        val countdown = blockText(waitSeconds.toString(), 58f, Typeface.BOLD)
        val guidance = blockText(
            "Warte $waitSeconds Sekunden. Danach kannst du bewusst fortfahren.",
            16f,
            Typeface.NORMAL,
        )
        lateinit var allButtons: List<Button>
        val confirmButtons = GrantVariant.entries.map { variant ->
            Button(context).apply {
                text = confirmationLabel(variant)
                isEnabled = false
                setOnClickListener {
                    allButtons.forEach { it.isEnabled = false }
                    onConfirm(variant)
                }
            }
        }
        val abortButton = Button(context).apply {
            text = "Abbrechen und zum Home-Screen"
            setOnClickListener {
                allButtons.forEach { it.isEnabled = false }
                onAbort()
            }
        }
        allButtons = confirmButtons + abortButton
        val root = blockRoot(
            title = title,
            reason = reason,
            extraViews = listOf(
                spacer(24),
                countdown,
                guidance,
                spacer(20),
            ) + confirmButtons.flatMap { listOf(it, spacer(8)) } + abortButton,
        )
        val added = addViewSafely(root, fullScreenParams())
        if (!added) return false
        blockView = root

        frictionCountdown = object : CountDownTimer(FRICTION_WAIT_MILLIS, 250L) {
            override fun onTick(millisUntilFinished: Long) {
                countdown.text = ((millisUntilFinished + 999L) / 1_000L).toString()
            }

            override fun onFinish() {
                countdown.text = "Bereit"
                guidance.text = "Wähle eine Freigabe oder brich ab."
                confirmButtons.forEach { it.isEnabled = true }
            }
        }.start()
        return true
    }

    fun showHardBlock(
        title: String,
        reason: String,
        nextRelease: String,
        onAbort: () -> Unit,
    ): Boolean {
        dismissMinuteCountdown()
        dismissBlock()

        val homeButton = Button(context).apply {
            text = "Zum Home-Screen"
            setOnClickListener {
                isEnabled = false
                onAbort()
            }
        }
        val root = blockRoot(
            title = title,
            reason = reason,
            extraViews = listOf(
                spacer(28),
                blockText(nextRelease, 20f, Typeface.BOLD),
                spacer(28),
                homeButton,
            ),
        )
        return addViewSafely(root, fullScreenParams()).also { added ->
            if (added) blockView = root
        }
    }

    fun dismissMinuteCountdown() {
        countdownView?.let(::removeViewSafely)
        countdownView = null
    }

    fun dismissBlock() {
        frictionCountdown?.cancel()
        blockView?.let(::removeViewSafely)
        blockView = null
    }

    fun dismissAll() {
        dismissMinuteCountdown()
        dismissBlock()
    }

    private fun blockRoot(
        title: String,
        reason: String,
        extraViews: List<View>,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(28), dp(44), dp(28), dp(44))
        setBackgroundColor(Color.rgb(16, 20, 18))
        isClickable = true
        isFocusable = true
        addView(blockText(title, 30f, Typeface.BOLD))
        addView(spacer(12))
        addView(blockText(reason, 18f, Typeface.NORMAL))
        extraViews.forEach(::addView)
    }

    private fun blockText(value: String, sizeSp: Float, style: Int): TextView =
        TextView(context).apply {
            text = value
            setTextColor(Color.WHITE)
            textSize = sizeSp
            typeface = Typeface.create(Typeface.DEFAULT, style)
            gravity = Gravity.CENTER
        }

    private fun spacer(heightDp: Int): Space = Space(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
    }

    private fun fullScreenParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.OPAQUE,
    ).apply {
        gravity = Gravity.FILL
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun addViewSafely(view: View, params: WindowManager.LayoutParams): Boolean = try {
        windowManager.addView(view, params)
        true
    } catch (_: RuntimeException) {
        false
    }

    private fun removeViewSafely(view: View) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: RuntimeException) {
            // The window can already be gone while the service is tearing down.
        }
    }

    private fun roundedBackground(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val FRICTION_WAIT_MILLIS = 5_000L
    }
}
