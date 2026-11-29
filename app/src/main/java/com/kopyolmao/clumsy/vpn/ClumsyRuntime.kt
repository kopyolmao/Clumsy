package com.kopyolmao.clumsy.vpn

import com.kopyolmao.clumsy.data.EffectMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom

/** Probabilistic packet gate. Idle passes traffic untouched; filtering drops per mode. */
class TrafficGate {

    @Volatile
    var mode: EffectMode = EffectMode.DROP

    @Volatile
    var clientLossPercent: Int = 0

    @Volatile
    var serverLossPercent: Int = 0

    @Volatile
    var clientLagMs: Int = 200

    @Volatile
    var serverLagMs: Int = 200

    @Volatile
    var throttleKbps: Int = 128

    @Volatile
    var reorderPercent: Int = 10

    @Volatile
    var duplicatePercent: Int = 10

    @Volatile
    var tamperPercent: Int = 10

    /** Loss simulation. Off until the user presses Play; turns off when the timer ends. */
    @Volatile
    var filtering: Boolean = false

    /** Optional: drop every client-side packet after the timer, until Pause is pressed. */
    @Volatile
    var blockClient: Boolean = false

    fun allowOutbound(): Boolean =
        !blockClient && (
            !filtering ||
                mode != EffectMode.DROP ||
                ThreadLocalRandom.current().nextInt(100) >= clientLossPercent
            )

    fun allowInbound(): Boolean =
        !filtering ||
            mode != EffectMode.DROP ||
            ThreadLocalRandom.current().nextInt(100) >= serverLossPercent

    /** Do not retransmit faster than the artificial round trip. */
    fun tcpRetransmitTimeoutMs(): Long =
        if (filtering && mode == EffectMode.LAG) {
            (clientLagMs + serverLagMs + 500L).coerceAtLeast(400L)
        } else {
            400L
        }
}

data class ClumsyRuntimeState(
    val running: Boolean = false,
    val filtering: Boolean = false,
    val blockingClient: Boolean = false,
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
        gate.blockClient = false
        _state.value = ClumsyRuntimeState(running = true)
    }

    fun onFilteringStarted(remainingSeconds: Float) {
        gate.filtering = true
        gate.blockClient = false
        _state.value = _state.value.copy(
            filtering = true,
            blockingClient = false,
            remainingSeconds = remainingSeconds,
            error = null,
        )
    }

    fun onEffectError(message: String) {
        gate.filtering = false
        gate.blockClient = false
        _state.value = _state.value.copy(
            filtering = false,
            blockingClient = false,
            remainingSeconds = 0f,
            error = message,
        )
    }

    fun onCountdown(remainingSeconds: Float) {
        _state.value = _state.value.copy(remainingSeconds = remainingSeconds)
    }

    fun onClientBlocked() {
        gate.filtering = false
        gate.blockClient = true
        _state.value = _state.value.copy(
            filtering = false,
            blockingClient = true,
            remainingSeconds = 0f,
        )
    }

    fun onFilteringStopped() {
        gate.filtering = false
        gate.blockClient = false
        _state.value = _state.value.copy(
            filtering = false,
            blockingClient = false,
            remainingSeconds = 0f,
        )
    }

    fun onStopped() {
        gate.filtering = false
        gate.blockClient = false
        _state.value = ClumsyRuntimeState()
    }

    fun onError(message: String) {
        gate.filtering = false
        gate.blockClient = false
        _state.value = ClumsyRuntimeState(error = message)
    }
}
