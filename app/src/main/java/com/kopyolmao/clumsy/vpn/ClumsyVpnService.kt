package com.kopyolmao.clumsy.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kopyolmao.clumsy.ui.MainActivity
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.data.ClumsyProfile
import com.kopyolmao.clumsy.data.ClumsySettings
import com.kopyolmao.clumsy.data.EffectMode
import com.kopyolmao.clumsy.data.OverlayPositions
import com.kopyolmao.clumsy.data.UiSettings
import com.kopyolmao.clumsy.overlay.OverlayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground VpnService running the Clumsy packet gate and the floating control. */
class ClumsyVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val starting = AtomicBoolean(false)
    private val engineLock = Any()

    @Volatile
    private var serviceStarted = false

    @Volatile
    private var engine: TunnelEngine? = null

    @Volatile
    private var overlay: OverlayController? = null
    private var countdownJob: Job? = null
    private var settingsJob: Job? = null
    private var uiJob: Job? = null

    private val protector = object : SocketProtector {
        override fun protect(socket: Socket): Boolean = this@ClumsyVpnService.protect(socket)
        override fun protect(socket: DatagramSocket): Boolean = this@ClumsyVpnService.protect(socket)
    }

    override fun onCreate() {
        super.onCreate()
        ClumsySettings.init(this)
        UiSettings.init(this)
        OverlayPositions.init(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> togglePause()
            else -> startTunnel()
        }
        return START_STICKY
    }

    override fun onRevoke() {
        Log.i(TAG, "VPN permission revoked")
        stopTunnel()
    }

    override fun onDestroy() {
        stopTunnel()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ start

    private fun startTunnel() {
        if (serviceStarted) return
        serviceStarted = true

        ClumsySettings.init(this)
        ClumsyRuntime.onStarted()
        enterForeground()
        scope.launch {
            withContext(Dispatchers.Main) {
                val controller = OverlayController(this@ClumsyVpnService) { profileId ->
                    toggleProfile(profileId)
                }
                overlay = controller
                controller.show()
                controller.applyColors(
                    UiSettings.state.value.buttonColor,
                    UiSettings.state.value.timerColor,
                )
            }
            render()
            watchSettings()
            watchUiSettings()
            Log.i(TAG, "Service ready; tunnel will start on Play")
        }
    }

    /**
     * The VPN interface exists only while a simulation runs. Idle traffic therefore
     * never passes through the userspace stack and stays completely normal.
     */
    private fun startSimulation(profile: ClumsyProfile) {
        if (!starting.compareAndSet(false, true)) return
        scope.launch {
            try {
                applyProfileToGate(profile)
                val tun = try {
                    buildTunInterface()
                } catch (e: Exception) {
                    ClumsyRuntime.onEffectError(e.message ?: "VPN setup failed")
                    render()
                    return@launch
                }
                if (!serviceStarted) {
                    runCatching { tun.close() }
                    return@launch
                }
                val started = synchronized(engineLock) {
                    if (!serviceStarted) {
                        false
                    } else {
                        engine = TunnelEngine(tun, MTU, ClumsyRuntime.gate, protector)
                            .also { it.start() }
                        true
                    }
                }
                if (!started) {
                    runCatching { tun.close() }
                    return@launch
                }
                startFiltering(profile)
                Log.i(TAG, "Tunnel established for ${profile.name}")
            } finally {
                starting.set(false)
            }
        }
    }

    private fun buildTunInterface(): ParcelFileDescriptor {
        val builder = Builder()
            .setSession("Clumsy")
            .setMtu(MTU)
            .addAddress(TUN_ADDRESS, TUN_PREFIX)
            .addDnsServer(DNS_SERVER)
            .addDnsServer(DNS_SERVER_ALT)
            .setBlocking(true)
            .setConfigureIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )

        // Old builds blackholed IPv6; that makes dual-stack apps look unstable. Only
        // capture IPv4 so IPv6 uses the underlying network normally.
        builder.addRoute("0.0.0.0", 0)
        runCatching { builder.addDisallowedApplication(packageName) }

        return builder.establish() ?: error("System refused the VPN interface")
    }

    private fun watchSettings() {
        settingsJob?.cancel()
        settingsJob = scope.launch {
            ClumsySettings.state.collect { configs ->
                applyProfileToGate(configs.active)
                render()
            }
        }
    }

    private fun applyProfileToGate(profile: ClumsyProfile) {
        ClumsyRuntime.gate.mode = profile.mode
        ClumsyRuntime.gate.clientLossPercent = profile.clientLossPercent
        ClumsyRuntime.gate.serverLossPercent = profile.serverLossPercent
        ClumsyRuntime.gate.clientLagMs = profile.clientLagMs
        ClumsyRuntime.gate.serverLagMs = profile.serverLagMs
        ClumsyRuntime.gate.throttleKbps = profile.throttleKbps
        ClumsyRuntime.gate.reorderPercent = profile.reorderPercent
        ClumsyRuntime.gate.duplicatePercent = profile.duplicatePercent
        ClumsyRuntime.gate.tamperPercent = profile.tamperPercent
    }

    private fun watchUiSettings() {
        uiJob?.cancel()
        uiJob = scope.launch {
            UiSettings.state.collect { settings ->
                overlay?.applyColors(settings.buttonColor, settings.timerColor)
            }
        }
    }

    // ------------------------------------------------------------- pause / play

    private fun togglePause() {
        toggleProfile(ClumsySettings.activeProfile.id)
    }

    /** One config at a time. Tapping a different button while active does nothing. */
    private fun toggleProfile(profileId: String) {
        val configs = ClumsySettings.state.value
        val selected = configs.active
        val effectRunning = ClumsyRuntime.gate.filtering || ClumsyRuntime.gate.blockClient

        if (effectRunning) {
            if (profileId == selected.id) stopFiltering()
            return
        }
        if (engine != null || starting.get()) return

        val profile = configs.profiles.firstOrNull { it.id == profileId } ?: return
        if (profile.id != selected.id) ClumsySettings.selectProfile(profile.id)
        startSimulation(profile)
    }

    /** Play: start dropping packets and start the countdown at the same time. */
    private fun startFiltering(profile: ClumsyProfile) {
        if (!serviceStarted) return
        val seconds = profile.resumeDelaySeconds
        ClumsyRuntime.onFilteringStarted(seconds)
        render()

        countdownJob?.cancel()
        countdownJob = scope.launch {
            val end = SystemClock.elapsedRealtime() +
                (seconds.coerceAtLeast(ClumsyProfile.MIN_RESUME_DELAY) * 1_000f).toLong()
            var lastNotified = 0L
            while (true) {
                val remainingMs = end - SystemClock.elapsedRealtime()
                if (remainingMs <= 0L) break
                ClumsyRuntime.onCountdown(remainingMs / 1_000f)
                renderOverlay()
                val now = SystemClock.elapsedRealtime()
                if (now - lastNotified >= 500L) {
                    lastNotified = now
                    updateNotification()
                }
                delay(COUNTDOWN_TICK_MS)
            }
            countdownJob = null
            if (profile.mode != EffectMode.DROP && profile.deleteClientAfterTimer) {
                ClumsyRuntime.onClientBlocked()
                render()
            } else {
                stopFiltering()
            }
        }
    }

    /** Pause: skip the remaining countdown and return to normal traffic immediately. */
    private fun skipCountdown() {
        stopFiltering()
    }

    private fun stopFiltering() {
        countdownJob?.cancel()
        countdownJob = null
        ClumsyRuntime.onFilteringStopped()
        closeEngine()
        render()
    }

    private fun closeEngine() {
        synchronized(engineLock) {
            engine?.stop()
            engine = null
        }
    }

    // ------------------------------------------------------------------- stop

    private fun stopTunnel() {
        serviceStarted = false
        countdownJob?.cancel()
        countdownJob = null
        settingsJob?.cancel()
        settingsJob = null
        uiJob?.cancel()
        uiJob = null
        starting.set(false)

        closeEngine()

        overlay?.remove()
        overlay = null

        ClumsyRuntime.onStopped()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // -------------------------------------------------------------- notification

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        manager.createNotificationChannel(channel)
    }

    private fun enterForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
    }

    private fun buildNotification(): Notification {
        val state = ClumsyRuntime.state.value
        val text = when {
            state.blockingClient -> getString(R.string.status_blocking_client)
            state.filtering -> getString(
                R.string.status_filtering,
                formatSeconds(state.remainingSeconds),
            )
            state.running -> getString(R.string.status_running)
            else -> getString(R.string.status_stopped)
        }

        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ClumsyVpnService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ClumsyVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val active = state.filtering || state.blockingClient
        val actionLabel = if (active) R.string.pause_action else R.string.resume_action
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (active) R.drawable.ic_pause else R.drawable.ic_play)
            .setContentTitle(
                if (active) {
                    "${getString(R.string.app_name)} · ${ClumsySettings.activeProfile.name}"
                } else {
                    getString(R.string.app_name)
                },
            )
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(
                0,
                getString(actionLabel),
                toggleIntent,
            )
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .build()
    }

    private fun updateNotification() {
        if (!serviceStarted) return
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun renderOverlay() {
        val state = ClumsyRuntime.state.value
        val configs = ClumsySettings.state.value
        overlay?.sync(
            profiles = configs.profiles,
            selectedId = configs.activeId,
            running = state.running,
            filtering = state.filtering,
            blockingClient = state.blockingClient,
            remainingSeconds = state.remainingSeconds,
        )
    }

    private fun render() {
        renderOverlay()
        updateNotification()
    }

    companion object {
        private const val TAG = "ClumsyVpn"
        private const val CHANNEL_ID = "clumsy_tunnel"
        private const val NOTIFICATION_ID = 1001
        private const val COUNTDOWN_TICK_MS = 100L
        private const val MTU = 1500
        private const val TUN_ADDRESS = "10.215.173.1"
        private const val TUN_PREFIX = 24
        private const val DNS_SERVER = "1.1.1.1"
        private const val DNS_SERVER_ALT = "8.8.8.8"

        const val ACTION_START = "com.kopyolmao.clumsy.action.START"
        const val ACTION_STOP = "com.kopyolmao.clumsy.action.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.kopyolmao.clumsy.action.TOGGLE_PAUSE"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ClumsyVpnService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, ClumsyVpnService::class.java).setAction(ACTION_STOP),
            )
        }

        fun togglePause(context: Context) {
            context.startService(
                Intent(context, ClumsyVpnService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            )
        }
    }
}
