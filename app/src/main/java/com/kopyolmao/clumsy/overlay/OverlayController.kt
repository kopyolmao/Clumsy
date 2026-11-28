package com.kopyolmao.clumsy.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.vpn.formatSeconds

/**
 * Floating play/pause control. Lives in the foreground service, so it stays on screen
 * while the app is backgrounded (requires SYSTEM_ALERT_WINDOW).
 */
class OverlayController(
    private val context: Context,
    private val onToggle: () -> Unit,
) {

    private val main = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: View? = null
    private var button: ImageView? = null
    private var badge: TextView? = null

    @Suppress("DEPRECATION")
    fun show() {
        if (root != null || !Settings.canDrawOverlays(context)) return
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager? ?: return
        windowManager = manager

        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val toggle = ImageView(context).apply {
            setImageResource(R.drawable.ic_play)
            background = ContextCompat.getDrawable(context, R.drawable.overlay_button_bg)
            contentDescription = context.getString(R.string.overlay_pause)
            setPadding((14 * density).toInt(), (14 * density).toInt(), (14 * density).toInt(), (14 * density).toInt())
            setOnClickListener { onToggle() }
        }

        val seconds = TextView(context).apply {
            setTextColor(Color.parseColor("#FFFFEB3B"))
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = ContextCompat.getDrawable(context, R.drawable.overlay_badge_bg)
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            visibility = View.GONE
        }

        row.addView(toggle, LinearLayout.LayoutParams((56 * density).toInt(), (56 * density).toInt()))
        row.addView(
            seconds,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = (10 * density).toInt() },
        )

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (16 * density).toInt()
            y = (180 * density).toInt()
        }

        runCatching { manager.addView(row, params) }
            .onSuccess {
                windowManager = manager
                root = row
                button = toggle
                badge = seconds
            }
    }

    fun render(
        running: Boolean,
        filtering: Boolean,
        blockingClient: Boolean,
        remainingSeconds: Float,
    ) {
        main.post {
            val toggle = button ?: return@post
            val seconds = badge ?: return@post
            val active = filtering || blockingClient
            toggle.setImageResource(if (active) R.drawable.ic_pause else R.drawable.ic_play)
            toggle.contentDescription = context.getString(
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
            if (!running) {
                toggle.visibility = View.GONE
                seconds.visibility = View.GONE
            }
        }
    }

    fun remove() {
        main.post {
            root?.let { view ->
                runCatching { windowManager?.removeView(view) }
            }
            root = null
            button = null
            badge = null
            windowManager = null
        }
    }
}
