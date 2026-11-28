package com.kopyolmao.clumsy.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ThreadLocalRandom

/** Probabilistic packet gate. Paused means "drop everything" until the countdown ends. */
class TrafficGate {

    @Volatile
    var clientLossPercent: Int = 0

    @Volatile
    var serverLossPercent: Int = 0

    @Volatile
    var paused: Boolean = false

    fun allowOutbound(): Boolean = !paused && ThreadLocalRandom.current().nextInt(100) >= clientLossPercent

    fun allowInbound(): Boolean = !paused && ThreadLocalRandom.current().nextInt(100) >= serverLossPercent
}

data class ClumsyRuntimeState(
    val running: Boolean = false,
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
        gate.paused = false
        _state.value = ClumsyRuntimeState(running = true)
    }

    fun onPaused(remainingSeconds: Int) {
        gate.paused = true
        _state.value = _state.value.copy(paused = true, remainingSeconds = remainingSeconds)
    }

    fun onCountdownTick(remainingSeconds: Int) {
        _state.value = _state.value.copy(remainingSeconds = remainingSeconds)
    }

    fun onResumed() {
        gate.paused = false
        _state.value = _state.value.copy(paused = false, remainingSeconds = 0)
    }

    fun onStopped() {
        gate.paused = false
        _state.value = ClumsyRuntimeState()
    }

    fun onError(message: String) {
        gate.paused = false
        _state.value = ClumsyRuntimeState(error = message)
    }
}
