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
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.data.ClumsyProfile
import com.kopyolmao.clumsy.data.OverlayPositions
import com.kopyolmao.clumsy.data.OverlaySettings
import com.kopyolmao.clumsy.data.UiSettings
import com.kopyolmao.clumsy.vpn.formatSeconds
import kotlin.math.abs
import kotlin.math.max

/**
 * One rectangular floating control per config, up to five. Tap starts/stops that config's
 * loss. Hold to drag the individual button; positions are saved. Only one config runs.
 */
class OverlayController(
    private val context: Context,
    private val onToggle: (String) -> Unit,
) {

    private val main = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var attached = false
    private val pills = LinkedHashMap<String, Pill>()

    private var buttonColor = OverlaySettings.DEFAULT_BUTTON_COLOR
    private var timerColor = OverlaySettings.DEFAULT_TIMER_COLOR

    @Suppress("DEPRECATION")
    fun show() {
        if (!Settings.canDrawOverlays(context)) return
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager? ?: return
        windowManager = manager
        attached = true
        buttonColor = UiSettings.state.value.buttonColor
        timerColor = UiSettings.state.value.timerColor
    }

    fun sync(
        profiles: List<ClumsyProfile>,
        selectedId: String,
        running: Boolean,
        filtering: Boolean,
        blockingClient: Boolean,
        remainingSeconds: Float,
    ) {
        main.post {
            val manager = windowManager ?: return@post
            if (!attached || !Settings.canDrawOverlays(context)) return@post

            val ids = profiles.mapTo(HashSet()) { it.id }
            val iterator = pills.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key !in ids) {
                    runCatching { manager.removeView(entry.value.container) }
                    OverlayPositions.remove(entry.key)
                    iterator.remove()
                }
            }

            val effectRunning = filtering || blockingClient
            profiles.forEachIndexed { index, profile ->
                val pill = pills.getOrPut(profile.id) { createPill(profile, index, manager) }
                val isRunningConfig = profile.id == selectedId && effectRunning
                pill.update(
                    profile = profile,
                    effectRunning = effectRunning,
                    isRunningConfig = isRunningConfig,
                    filtering = profile.id == selectedId && filtering,
                    remainingSeconds = remainingSeconds,
                    tapAllowed = !effectRunning || profile.id == selectedId,
                    running = running,
                    visible = profile.showInOverlay,
                )
            }
        }
    }

    fun applyColors(buttonColor: Int, timerColor: Int) {
        main.post {
            this@OverlayController.buttonColor = buttonColor
            this@OverlayController.timerColor = timerColor
            pills.values.forEach { it.applyColors() }
        }
    }

    fun remove() {
        main.post {
            val manager = windowManager
            pills.values.forEach { pill ->
                main.removeCallbacks(pill.startDrag)
                manager?.let { runCatching { it.removeView(pill.container) } }
            }
            pills.clear()
            windowManager = null
            attached = false
        }
    }

    private fun createPill(
        profile: ClumsyProfile,
        index: Int,
        manager: WindowManager,
    ): Pill {
        val density = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = rectangleDrawable(buttonColor, Color.WHITE, 2)
        }

        val dot = View(context).apply {
            background = dotDrawable()
            visibility = View.GONE
        }
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_play)
            contentDescription = context.getString(R.string.overlay_start)
        }
        val label = TextView(context).apply {
            text = profile.name
            textSize = 13f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(110)
        }
        val timer = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(timerColor)
            visibility = View.GONE
        }

        container.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply {
            marginEnd = dp(7)
        })
        container.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            marginEnd = dp(7)
        })
        container.addView(label, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        container.addView(timer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(8) })

        val safe = safeBounds()
        val saved = OverlayPositions.load(profile.id)
        val defaultX = (safe.right - dp(240)).coerceAtLeast(safe.left)
        val defaultY = (safe.top + dp(110) + index * dp(58))
            .coerceIn(safe.top, max(safe.top, safe.bottom - dp(48)))
        val x = saved?.first?.coerceIn(safe.left, max(safe.left, safe.right - dp(200))) ?: defaultX
        val y = saved?.second?.coerceIn(safe.top, max(safe.top, safe.bottom - dp(48))) ?: defaultY

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            dp(46),
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

        manager.addView(container, layout)
        val pill = Pill(profile.id, container, icon, label, timer, dot, layout)
        container.setOnTouchListener { _, event ->
            pill.handleTouch(event)
            true
        }
        return pill
    }

    private inner class Pill(
        val id: String,
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val timer: TextView,
        val dot: View,
        val layout: WindowManager.LayoutParams,
    ) {
        var dragging = false
        var moved = false
        var tapAllowed = true
        var runningConfig = false
        var dimmed = false
        var lastRingDrag = false
        var lastRingRunning = false
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0

        val startDrag = Runnable {
            dragging = true
            container.alpha = 1f
            refreshRing(true)
            container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        fun update(
            profile: ClumsyProfile,
            effectRunning: Boolean,
            isRunningConfig: Boolean,
            filtering: Boolean,
            remainingSeconds: Float,
            tapAllowed: Boolean,
            running: Boolean,
            visible: Boolean,
        ) {
            this.tapAllowed = tapAllowed
            runningConfig = isRunningConfig
            container.visibility = if (running && visible) View.VISIBLE else View.GONE
            if (label.text.toString() != profile.name) label.text = profile.name
            val iconRes = if (isRunningConfig) R.drawable.ic_pause else R.drawable.ic_play
            if (icon.tag != iconRes) {
                icon.setImageResource(iconRes)
                icon.tag = iconRes
            }
            container.contentDescription = context.getString(
                if (isRunningConfig) R.string.overlay_pause else R.string.overlay_start,
            )
            if (isRunningConfig && filtering) {
                val text = context.getString(
                    R.string.overlay_seconds,
                    formatSeconds(remainingSeconds),
                )
                if (timer.visibility != View.VISIBLE || timer.text.toString() != text) {
                    timer.visibility = View.VISIBLE
                    timer.text = text
                }
            } else if (timer.visibility != View.GONE) {
                timer.visibility = View.GONE
            }
            dot.visibility = if (isRunningConfig) View.VISIBLE else View.GONE
            dimmed = effectRunning && !isRunningConfig
            val alpha = if (dimmed) 0.45f else 1f
            if (container.alpha != alpha) container.alpha = alpha
            refreshRing(dragging)
        }

        fun applyColors() {
            refreshRing(dragging, force = true)
            timer.setTextColor(timerColor)
        }

        private fun refreshRing(drag: Boolean, force: Boolean = false) {
            if (!force && drag == lastRingDrag && runningConfig == lastRingRunning) return
            lastRingDrag = drag
            lastRingRunning = runningConfig
            container.background = rectangleDrawable(
                color = buttonColor,
                strokeColor = if (drag || runningConfig) DRAG_RING else Color.WHITE,
                strokeWidth = if (drag) 4 else 2,
            )
        }

        fun handleTouch(event: MotionEvent) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!Settings.canDrawOverlays(context)) return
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
                    if (dragging) {
                        val safe = safeBounds()
                        val width = container.width.takeIf { it > 0 } ?: dp(200)
                        layout.x = (startX + (event.rawX - downRawX)).toInt()
                            .coerceIn(safe.left, max(safe.left, safe.right - width))
                        layout.y = (startY + (event.rawY - downRawY)).toInt()
                            .coerceIn(safe.top, max(safe.top, safe.bottom - container.height))
                        runCatching { windowManager?.updateViewLayout(container, layout) }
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
                    main.removeCallbacks(startDrag)
                    container.alpha = if (dimmed) 0.45f else 1f
                    dragging = false
                    refreshRing(false)
                    if (wasDragging) {
                        OverlayPositions.save(id, layout.x, layout.y)
                    } else if (!moved && tapAllowed) {
                        onToggle(id)
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(startDrag)
                    container.alpha = if (dimmed) 0.45f else 1f
                    dragging = false
                    refreshRing(false)
                }
            }
        }
    }

    private fun rectangleDrawable(
        color: Int,
        strokeColor: Int,
        strokeWidth: Int,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(color)
            setStroke(dp(strokeWidth), strokeColor)
        }

    private fun dotDrawable(): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(DRAG_RING)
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
        return Rect(
            0,
            systemBarHeight("status_bar_height"),
            display.widthPixels,
            display.heightPixels - systemBarHeight("navigation_bar_height"),
        )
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
