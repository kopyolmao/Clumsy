package com.kopyolmao.clumsy.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ThreadLocalRandom

/** Probabilistic packet gate. Idle and paused both pass traffic untouched. */
class TrafficGate {

    @Volatile
    var clientLossPercent: Int = 0

    @Volatile
    var serverLossPercent: Int = 0

    /** Loss simulation. Off until the user presses Play. */
    @Volatile
    var filtering: Boolean = false

    /** Countdown blackout: all traffic held until the timer ends. */
    @Volatile
    var paused: Boolean = false

    fun allowOutbound(): Boolean =
        !paused && (!filtering || ThreadLocalRandom.current().nextInt(100) >= clientLossPercent)

    fun allowInbound(): Boolean =
        !paused && (!filtering || ThreadLocalRandom.current().nextInt(100) >= serverLossPercent)
}

data class ClumsyRuntimeState(
    val running: Boolean = false,
    val filtering: Boolean = false,
    val paused: Boolean = false,
    val remainingSeconds: Int = 0,
    val error: String? = null,
)

/** Process-wide bridge between the VPN service, its overlay and the Compose UI. */
object ClumsyRuntime {

    val gate = TrafficGate()

    private val _state = MutableStateFlow(ClumsyRuntimeState())
    val state: StateFlow<ClumsyRuntimeState> = _state.asStateFlow()

    fun onStarted() {
        gate.filtering = false
        gate.paused = false
        _state.value = ClumsyRuntimeState(running = true)
    }

    fun onFilteringStarted() {
        gate.filtering = true
        gate.paused = false
        _state.value = _state.value.copy(filtering = true, paused = false, remainingSeconds = 0)
    }

    fun onPaused(remainingSeconds: Int) {
        gate.filtering = false
        gate.paused = true
        _state.value = _state.value.copy(
            filtering = false,
            paused = true,
            remainingSeconds = remainingSeconds,
        )
    }

    fun onCountdownTick(remainingSeconds: Int) {
        _state.value = _state.value.copy(remainingSeconds = remainingSeconds)
    }

    fun onResumed() {
        gate.filtering = false
        gate.paused = false
        _state.value = _state.value.copy(filtering = false, paused = false, remainingSeconds = 0)
    }

    fun onStopped() {
        gate.filtering = false
        gate.paused = false
        _state.value = ClumsyRuntimeState()
    }

    fun onError(message: String) {
        gate.filtering = false
        gate.paused = false
        _state.value = ClumsyRuntimeState(error = message)
    }
}
