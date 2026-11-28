package com.kopyolmao.clumsy.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OverlaySettings(
    val buttonColor: Int = DEFAULT_BUTTON_COLOR,
    val timerColor: Int = DEFAULT_TIMER_COLOR,
    val holdSeconds: Float = DEFAULT_HOLD_SECONDS,
) {
    companion object {
        const val DEFAULT_BUTTON_COLOR = 0xCC161616.toInt()
        const val DEFAULT_TIMER_COLOR = 0xFFFFEB3B.toInt()
        const val DEFAULT_HOLD_SECONDS = 2f
        const val MIN_HOLD_SECONDS = 0.5f
        const val MAX_HOLD_SECONDS = 30f
    }
}

/** Floating-button appearance and drag gesture settings. */
object UiSettings {

    private const val PREFS = "clumsy_ui"
    private const val KEY_BUTTON_COLOR = "button_color"
    private const val KEY_TIMER_COLOR = "timer_color"
    private const val KEY_HOLD_SECONDS = "hold_seconds"

    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(OverlaySettings())
    val state: StateFlow<OverlaySettings> = _state.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = stored
        _state.value = OverlaySettings(
            buttonColor = stored.getInt(KEY_BUTTON_COLOR, OverlaySettings.DEFAULT_BUTTON_COLOR),
            timerColor = stored.getInt(KEY_TIMER_COLOR, OverlaySettings.DEFAULT_TIMER_COLOR),
            holdSeconds = stored.getFloat(KEY_HOLD_SECONDS, OverlaySettings.DEFAULT_HOLD_SECONDS)
                .coerceIn(OverlaySettings.MIN_HOLD_SECONDS, OverlaySettings.MAX_HOLD_SECONDS),
        )
    }

    fun updateButtonColor(color: Int) = update { it.copy(buttonColor = color) }

    fun updateTimerColor(color: Int) = update { it.copy(timerColor = color) }

    fun updateHoldSeconds(seconds: Float) = update {
        it.copy(
            holdSeconds = seconds.coerceIn(
                OverlaySettings.MIN_HOLD_SECONDS,
                OverlaySettings.MAX_HOLD_SECONDS,
            ),
        )
    }

    private fun update(transform: (OverlaySettings) -> OverlaySettings) {
        val updated = transform(_state.value)
        _state.value = updated
        prefs?.edit()
            ?.putInt(KEY_BUTTON_COLOR, updated.buttonColor)
            ?.putInt(KEY_TIMER_COLOR, updated.timerColor)
            ?.putFloat(KEY_HOLD_SECONDS, updated.holdSeconds)
            ?.apply()
    }
}
