package com.kopyolmao.clumsy.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.data.OverlaySettings
import com.kopyolmao.clumsy.data.UiSettings
import com.kopyolmao.clumsy.vpn.formatSeconds
import kotlin.math.abs
import kotlin.math.max

/**
 * Floating control. Tap = play/pause; hold for the configured time to drag it.
 * The countdown is drawn inside the circular button.
 */
class OverlayController(
    private val context: Context,
    private val onToggle: () -> Unit,
) {

    private val main = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: FrameLayout? = null
    private var icon: ImageView? = null
    private var timer: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var sizePx: Int = 0

    private var dragging = false
    private var moved = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var buttonColor = OverlaySettings.DEFAULT_BUTTON_COLOR
    private var timerColor = OverlaySettings.DEFAULT_TIMER_COLOR

    private val startDrag = Runnable {
        val view = root ?: return@Runnable
        dragging = true
        view.alpha = 1f
        refreshRing(true)
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    @Suppress("DEPRECATION")
    fun show() {
        if (root != null || !Settings.canDrawOverlays(context)) return
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager? ?: return
        windowManager = manager

        val density = context.resources.displayMetrics.density
        sizePx = (64 * density).toInt()
        val settings = UiSettings.state.value
        buttonColor = settings.buttonColor
        timerColor = settings.timerColor

        val container = FrameLayout(context)
        container.background = circleDrawable(buttonColor)

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val toggle = ImageView(context).apply {
            setImageResource(R.drawable.ic_play)
            contentDescription = context.getString(R.string.overlay_start)
            setPadding(0, 0, 0, 0)
        }
        val countdown = TextView(context).apply {
            setTextColor(settings.timerColor)
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            visibility = View.GONE
        }
        column.addView(toggle, LinearLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt()))
        column.addView(countdown, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        container.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        container.setOnTouchListener { _, event ->
            handleTouch(event)
            true
        }

        val safe = safeBounds()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val layout = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (safe.right - sizePx - (16 * density).toInt())
                .coerceIn(safe.left, max(safe.left, safe.right - sizePx))
            y = (safe.top + (180 * density).toInt())
                .coerceIn(safe.top, max(safe.top, safe.bottom - sizePx))
        }

        runCatching { manager.addView(container, layout) }
            .onSuccess {
                root = container
                icon = toggle
                timer = countdown
                params = layout
            }
    }

    fun applyColors(buttonColor: Int, timerColor: Int) {
        main.post {
            this@OverlayController.buttonColor = buttonColor
            this@OverlayController.timerColor = timerColor
            refreshRing(dragging)
            timer?.setTextColor(timerColor)
        }
    }

    fun render(
        running: Boolean,
        filtering: Boolean,
        blockingClient: Boolean,
        remainingSeconds: Float,
    ) {
        main.post {
            val view = root ?: return@post
            val image = icon ?: return@post
            val seconds = timer ?: return@post
            val active = filtering || blockingClient
            view.visibility = if (running) View.VISIBLE else View.GONE
            image.setImageResource(if (active) R.drawable.ic_pause else R.drawable.ic_play)
            view.contentDescription = context.getString(
                if (active) R.string.overlay_pause else R.string.overlay_start,
            )
            if (filtering) {
                seconds.visibility = View.VISIBLE
                seconds.text = context.getString(
                    R.string.overlay_seconds,
                    formatSeconds(remainingSeconds),
                )
            } else {
                seconds.visibility = View.GONE
            }
            if (blockingClient) {
                seconds.visibility = View.GONE
            }
        }
    }

    fun remove() {
        main.post {
            handlerCleanup()
            root?.let { view ->
                runCatching { windowManager?.removeView(view) }
            }
            root = null
            icon = null
            timer = null
            params = null
            windowManager = null
        }
    }

    private fun handleTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!Settings.canDrawOverlays(context)) return
                val layout = params ?: return
                downRawX = event.rawX
                downRawY = event.rawY
                startX = layout.x
                startY = layout.y
                dragging = false
                moved = false
                main.removeCallbacks(startDrag)
                val holdMs = (UiSettings.state.value.holdSeconds * 1_000f).toLong()
                main.postDelayed(startDrag, holdMs)
            }

            MotionEvent.ACTION_MOVE -> {
                val layout = params ?: return
                val view = root ?: return
                if (dragging) {
                    val safe = safeBounds()
                    layout.x = (startX + (event.rawX - downRawX)).toInt()
                        .coerceIn(safe.left, max(safe.left, safe.right - sizePx))
                    layout.y = (startY + (event.rawY - downRawY)).toInt()
                        .coerceIn(safe.top, max(safe.top, safe.bottom - sizePx))
                    runCatching { windowManager?.updateViewLayout(view, layout) }
                    moved = true
                } else if (
                    abs(event.rawX - downRawX) > dp(12) ||
                    abs(event.rawY - downRawY) > dp(12)
                ) {
                    moved = true
                    main.removeCallbacks(startDrag)
                }
            }

            MotionEvent.ACTION_UP -> {
                val wasDragging = dragging
                handlerCleanup()
                root?.alpha = 1f
                refreshRing(false)
                dragging = false
                if (!wasDragging && !moved) onToggle()
            }

            MotionEvent.ACTION_CANCEL -> {
                handlerCleanup()
                root?.alpha = 1f
                refreshRing(false)
                dragging = false
            }
        }
    }

    private fun handlerCleanup() {
        main.removeCallbacks(startDrag)
        dragging = false
    }

    private fun refreshRing(active: Boolean) {
        root?.background = circleDrawable(
            color = buttonColor,
            strokeColor = if (active) DRAG_RING else Color.WHITE,
            strokeWidth = if (active) 4 else 2,
        )
    }

    private fun circleDrawable(
        color: Int,
        strokeColor: Int = Color.WHITE,
        strokeWidth: Int = 2,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(strokeWidth), strokeColor)
        }

    @Suppress("DEPRECATION")
    private fun safeBounds(): Rect {
        val manager = windowManager ?: return Rect(
            0,
            0,
            context.resources.displayMetrics.widthPixels,
            context.resources.displayMetrics.heightPixels,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = manager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.systemGestures(),
            )
            val bounds = metrics.bounds
            return Rect(
                bounds.left + insets.left,
                bounds.top + insets.top,
                bounds.right - insets.right,
                bounds.bottom - insets.bottom,
            )
        }
        val display = context.resources.displayMetrics
        val statusBar = systemBarHeight("status_bar_height")
        val navBar = systemBarHeight("navigation_bar_height")
        return Rect(0, statusBar, display.widthPixels, display.heightPixels - navBar)
    }

    private fun systemBarHeight(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val DRAG_RING = 0xFF4CAF50.toInt()
    }
}
