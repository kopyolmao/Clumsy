package com.kopyolmao.clumsy.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom

/** Probabilistic packet gate. Idle passes traffic untouched; filtering drops per slider. */
class TrafficGate {

    @Volatile
    var clientLossPercent: Int = 0

    @Volatile
    var serverLossPercent: Int = 0

    /** Loss simulation. Off until the user presses Play; turns off when the timer ends. */
    @Volatile
    var filtering: Boolean = false

    fun allowOutbound(): Boolean =
        !filtering || ThreadLocalRandom.current().nextInt(100) >= clientLossPercent

    fun allowInbound(): Boolean =
        !filtering || ThreadLocalRandom.current().nextInt(100) >= serverLossPercent
}

data class ClumsyRuntimeState(
    val running: Boolean = false,
    val filtering: Boolean = false,
    val remainingSeconds: Float = 0f,
    val error: String? = null,
)

/** Countdown display, one decimal: 1.8 s. */
fun formatSeconds(seconds: Float): String =
    String.format(Locale.US, "%.1f", seconds.coerceAtLeast(0f))

/** Process-wide bridge between the VPN service, its overlay and the Compose UI. */
object ClumsyRuntime {

    val gate = TrafficGate()

    private val _state = MutableStateFlow(ClumsyRuntimeState())
    val state: StateFlow<ClumsyRuntimeState> = _state.asStateFlow()

    fun onStarted() {
        gate.filtering = false
        _state.value = ClumsyRuntimeState(running = true)
    }

    fun onFilteringStarted(remainingSeconds: Float) {
        gate.filtering = true
        _state.value = _state.value.copy(filtering = true, remainingSeconds = remainingSeconds)
    }

    fun onCountdown(remainingSeconds: Float) {
        _state.value = _state.value.copy(remainingSeconds = remainingSeconds)
    }

    fun onFilteringStopped() {
        gate.filtering = false
        _state.value = _state.value.copy(filtering = false, remainingSeconds = 0f)
    }

    fun onStopped() {
        gate.filtering = false
        _state.value = ClumsyRuntimeState()
    }

    fun onError(message: String) {
        gate.filtering = false
        _state.value = ClumsyRuntimeState(error = message)
    }
}
