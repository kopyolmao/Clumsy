package com.kopyolmao.clumsy.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val DEFAULT_CLIENT_LOSS = 10
private const val DEFAULT_SERVER_LOSS = 10
private const val DEFAULT_RESUME_DELAY = 10f

data class ClumsyConfig(
    val clientLossPercent: Int = DEFAULT_CLIENT_LOSS,
    val serverLossPercent: Int = DEFAULT_SERVER_LOSS,
    val resumeDelaySeconds: Float = DEFAULT_RESUME_DELAY,
) {
    companion object {
        const val MAX_RESUME_DELAY = 300f
        const val MIN_RESUME_DELAY = 0.1f
    }
}

/** Shared, process-wide settings so the service sees UI changes immediately. */
object ClumsySettings {

    private const val PREFS = "clumsy_settings"
    private const val KEY_CLIENT = "client_loss"
    private const val KEY_SERVER = "server_loss"
    private const val KEY_DELAY = "resume_delay"

    private var prefs: SharedPreferences? = null

    private val _config = MutableStateFlow(ClumsyConfig())
    val config: StateFlow<ClumsyConfig> = _config.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = stored
        _config.value = ClumsyConfig(
            clientLossPercent = stored.getInt(KEY_CLIENT, DEFAULT_CLIENT_LOSS),
            serverLossPercent = stored.getInt(KEY_SERVER, DEFAULT_SERVER_LOSS),
            resumeDelaySeconds = readDelay(stored),
        )
    }

    /** Older builds stored the delay as an Int; accept both without crashing. */
    private fun readDelay(stored: SharedPreferences): Float =
        when (val value = stored.all[KEY_DELAY]) {
            is Float -> value
            is Int -> value.toFloat()
            is Long -> value.toFloat()
            else -> DEFAULT_RESUME_DELAY
        }

    fun updateClientLoss(percent: Int) = update { it.copy(clientLossPercent = percent.coerceIn(0, 100)) }

    fun updateServerLoss(percent: Int) = update { it.copy(serverLossPercent = percent.coerceIn(0, 100)) }

    fun updateResumeDelay(seconds: Float) = update {
        it.copy(
            resumeDelaySeconds = seconds.coerceIn(
                ClumsyConfig.MIN_RESUME_DELAY,
                ClumsyConfig.MAX_RESUME_DELAY,
            ),
        )
    }

    private fun update(transform: (ClumsyConfig) -> ClumsyConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        prefs?.edit()
            ?.putInt(KEY_CLIENT, updated.clientLossPercent)
            ?.putInt(KEY_SERVER, updated.serverLossPercent)
            ?.putFloat(KEY_DELAY, updated.resumeDelaySeconds)
            ?.apply()
    }
}
