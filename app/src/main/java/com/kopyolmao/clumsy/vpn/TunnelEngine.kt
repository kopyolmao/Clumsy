// Portions adapted from xVanTuring/free-proxy (Apache-2.0).
package com.kopyolmao.clumsy.vpn

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.kopyolmao.clumsy.data.EffectMode
import com.kopyolmao.clumsy.vpn.net.Ipv4Header
import com.kopyolmao.clumsy.vpn.net.PROTO_TCP
import com.kopyolmao.clumsy.vpn.net.PROTO_UDP
import com.kopyolmao.clumsy.vpn.net.PacketBuilder
import com.kopyolmao.clumsy.vpn.net.SessionKey
import com.kopyolmao.clumsy.vpn.net.TcpHeader
import com.kopyolmao.clumsy.vpn.net.UdpHeader
import com.kopyolmao.clumsy.vpn.net.seqAdvance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

interface TunWriter {
    fun enqueue(packet: ByteArray, length: Int)
}

/** Reads IP packets from the TUN device and forwards them through userspace sessions. */
class TunnelEngine(
    private val tunInterface: ParcelFileDescriptor,
    private val mtu: Int,
    private val gate: TrafficGate,
    private val protector: SocketProtector,
) : TunWriter {

    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "clumsy-io").apply { isDaemon = true }
    }
    private val ioDispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val directClient = DirectClient(protector)

    private val delayExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "clumsy-delay-out").apply { isDaemon = true }
        }
    private val inboundDelayExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "clumsy-delay-in").apply { isDaemon = true }
        }
    private val throttle = TokenBucket()
    private val delayedPackets = AtomicInteger()

    private val tcpSessions = ConcurrentHashMap<SessionKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<SessionKey, UdpSession>()
    private val writeQueue = ArrayBlockingQueue<ByteArray>(WRITE_QUEUE_SIZE)

    private var readerThread: Thread? = null
    private var writerThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        readerThread = Thread(::readLoop, "clumsy-tun-read").apply { start() }
        writerThread = Thread(::writeLoop, "clumsy-tun-write").apply { start() }
        scope.launch { housekeepingLoop() }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        tcpSessions.values.toList().forEach { it.finish() }
        udpSessions.values.toList().forEach { it.finish() }
        tcpSessions.clear()
        udpSessions.clear()
        scope.cancel()
        readerThread?.interrupt()
        writerThread?.interrupt()
        delayExecutor.shutdownNow()
        inboundDelayExecutor.shutdownNow()
        executor.shutdownNow()
        runCatching { tunInterface.close() }
    }

    private fun readLoop() {
        val input = FileInputStream(tunInterface.fileDescriptor)
        val buffer = ByteArray(mtu + HEADROOM)
        try {
            while (running.get()) {
                val length = input.read(buffer)
                if (length <= 0) continue
                // Client-side loss: packets leave the app but never reach the network.
                if (!gate.allowOutbound()) continue
                applyOutboundEffects(buffer, length)
            }
        } catch (e: Exception) {
            if (running.get()) Log.w(TAG, "TUN read stopped: ${e.message}")
        } finally {
            runCatching { input.close() }
        }
    }

    private fun dispatch(buffer: ByteArray, length: Int) {
        val ip = Ipv4Header.parse(buffer, length) ?: return
        when (ip.protocol) {
            PROTO_TCP -> handleTcp(ip, buffer)
            PROTO_UDP -> handleUdp(ip, buffer)
            else -> Unit
        }
    }

    private fun handleTcp(ip: Ipv4Header, buffer: ByteArray) {
        val tcp = TcpHeader.parse(buffer, ip.headerLength, ip.payloadLength) ?: return
        val key = SessionKey(ip.sourceIp, tcp.sourcePort, ip.destIp, tcp.destPort)
        val payloadOffset = ip.headerLength + tcp.dataOffset
        val payloadLength = ip.totalLength - payloadOffset
        if (payloadLength < 0) return

        val existing = tcpSessions[key]
        if (existing != null) {
            existing.onPacket(tcp, buffer, payloadOffset, payloadLength)
            return
        }

        if (!tcp.isSyn) {
            if (!tcp.isRst) sendReset(key, tcp)
            return
        }
        if (tcpSessions.size >= MAX_TCP_SESSIONS) {
            sendReset(key, tcp)
            return
        }

        val session = TcpSession(
            key = key,
            scope = scope,
            ioDispatcher = ioDispatcher,
            directClient = directClient,
            tun = this,
            mtu = mtu,
            retransmitTimeoutMs = { gate.tcpRetransmitTimeoutMs() },
            onFinished = { tcpSessions.remove(it) },
        )
        val raced = tcpSessions.putIfAbsent(key, session)
        if (raced != null) {
            raced.onPacket(tcp, buffer, payloadOffset, payloadLength)
        } else {
            session.open(tcp)
        }
    }

    private fun handleUdp(ip: Ipv4Header, buffer: ByteArray) {
        val udp = UdpHeader.parse(buffer, ip.headerLength, ip.payloadLength) ?: return
        val key = SessionKey(ip.sourceIp, udp.sourcePort, ip.destIp, udp.destPort)
        val payloadOffset = ip.headerLength + UdpHeader.SIZE
        val payloadLength = udp.payloadLength
        if (payloadLength <= 0) return

        val session = udpSessions[key] ?: run {
            if (udpSessions.size >= MAX_UDP_SESSIONS) return
            val created = UdpSession(
                key = key,
                scope = scope,
                ioDispatcher = ioDispatcher,
                protector = protector,
                tun = this,
                onFinished = { udpSessions.remove(it) },
            )
            udpSessions.putIfAbsent(key, created) ?: created
        }
        session.send(buffer.copyOfRange(payloadOffset, payloadOffset + payloadLength))
    }

    private fun applyOutboundEffects(buffer: ByteArray, length: Int) {
        if (!gate.filtering) {
            dispatch(buffer, length)
            return
        }
        when (gate.mode) {
            EffectMode.LAG -> {
                // Lag only delays: queue each packet independently, never discard.
                scheduleLagOutbound(buffer, length, gate.clientLagMs)
            }
            EffectMode.REORDER -> {
                if (chance(gate.reorderPercent)) {
                    scheduleDispatch(buffer, length, 50 + ThreadLocalRandom.current().nextInt(200))
                } else {
                    dispatch(buffer, length)
                }
            }
            EffectMode.DUPLICATE -> {
                dispatch(buffer, length)
                if (chance(gate.duplicatePercent)) scheduleDispatch(buffer, length, 15)
            }
            EffectMode.TAMPER -> {
                val copy = buffer.copyOf(length)
                tamper(copy)
                dispatch(copy, length)
            }
            EffectMode.THROTTLE -> {
                throttle.await(length, gate.throttleKbps)
                dispatch(buffer, length)
            }
            EffectMode.DROP -> dispatch(buffer, length)
        }
    }

    private fun scheduleDispatch(buffer: ByteArray, length: Int, delayMs: Int) {
        if (delayedPackets.get() >= MAX_DELAYED_PACKETS) return
        val copy = buffer.copyOf(length)
        delayedPackets.incrementAndGet()
        delayExecutor.schedule(
            {
                try {
                    if (running.get()) dispatch(copy, length)
                } finally {
                    delayedPackets.decrementAndGet()
                }
            },
            delayMs.coerceAtLeast(0).toLong(),
            TimeUnit.MILLISECONDS,
        )
    }

    private fun tamper(packet: ByteArray) {
        if (packet.size > Ipv4Header.MIN_SIZE) {
            val index = packet.size - 1
            packet[index] = (packet[index].toInt() xor 0x01).toByte()
        }
    }

    private fun chance(percent: Int): Boolean =
        percent > 0 && (percent >= 100 || ThreadLocalRandom.current().nextInt(100) < percent)

    private fun sendReset(key: SessionKey, tcp: TcpHeader) {
        val buffer = ByteArray(40)
        val payloadEnd = if (tcp.isSyn) 1 else 0
        val size = PacketBuilder.writeTcp(
            output = buffer,
            sourceIp = key.destIp,
            sourcePort = key.destPort,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            sequence = tcp.acknowledgment,
            acknowledgment = seqAdvance(tcp.sequence, payloadEnd),
            flags = TcpHeader.RST or TcpHeader.ACK,
            window = 0,
        )
        enqueue(buffer, size)
    }

    override fun enqueue(packet: ByteArray, length: Int) {
        if (!running.get()) return
        // Server-side loss: packets coming back from the internet never reach the app.
        if (!gate.allowInbound()) return
        if (!gate.filtering) {
            enqueueNow(packet, length)
            return
        }
        when (gate.mode) {
            EffectMode.LAG -> scheduleLagInbound(packet, length, gate.serverLagMs)
            EffectMode.REORDER -> {
                if (chance(gate.reorderPercent)) {
                    scheduleInbound(packet, length, 50 + ThreadLocalRandom.current().nextInt(200))
                } else {
                    enqueueNow(packet, length)
                }
            }
            EffectMode.DUPLICATE -> {
                enqueueNow(packet, length)
                if (chance(gate.duplicatePercent)) scheduleInbound(packet, length, 15)
            }
            EffectMode.TAMPER -> {
                val copy = packet.copyOf(length)
                tamper(copy)
                offerWrite(copy)
            }
            EffectMode.THROTTLE, EffectMode.DROP -> enqueueNow(packet, length)
        }
    }

    private fun enqueueNow(packet: ByteArray, length: Int) {
        offerWrite(packet.copyOf(length))
    }

    /** Per-packet lag: no global blocking and no cap-based drops. */
    private fun scheduleLagOutbound(buffer: ByteArray, length: Int, delayMs: Int) {
        if (delayMs <= 0) {
            dispatch(buffer, length)
            return
        }
        val copy = buffer.copyOf(length)
        delayExecutor.schedule(
            {
                if (running.get()) dispatch(copy, length)
            },
            delayMs.toLong(),
            TimeUnit.MILLISECONDS,
        )
    }

    private fun scheduleLagInbound(packet: ByteArray, length: Int, delayMs: Int) {
        if (delayMs <= 0) {
            putWrite(packet.copyOf(length))
            return
        }
        val copy = packet.copyOf(length)
        inboundDelayExecutor.schedule(
            {
                if (running.get()) putWrite(copy)
            },
            delayMs.toLong(),
            TimeUnit.MILLISECONDS,
        )
    }

    /** Lag must not drop, even when the writer is temporarily behind. */
    private fun putWrite(packet: ByteArray) {
        try {
            writeQueue.put(packet)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun scheduleInbound(packet: ByteArray, length: Int, delayMs: Int) {
        if (delayedPackets.get() >= MAX_DELAYED_PACKETS) return
        val copy = packet.copyOf(length)
        delayedPackets.incrementAndGet()
        inboundDelayExecutor.schedule(
            {
                try {
                    if (running.get()) offerWrite(copy)
                } finally {
                    delayedPackets.decrementAndGet()
                }
            },
            delayMs.coerceAtLeast(0).toLong(),
            TimeUnit.MILLISECONDS,
        )
    }

    private fun offerWrite(packet: ByteArray) {
        if (!writeQueue.offer(packet)) {
            Log.w(TAG, "TUN write queue full, dropping a packet")
        }
    }

    private fun writeLoop() {
        val output = FileOutputStream(tunInterface.fileDescriptor)
        try {
            while (running.get()) {
                val packet = writeQueue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                if (gate.filtering && gate.mode == EffectMode.THROTTLE) {
                    throttle.await(packet.size, gate.throttleKbps)
                }
                output.write(packet)
            }
        } catch (e: Exception) {
            if (running.get()) Log.w(TAG, "TUN write stopped: ${e.message}")
        } finally {
            runCatching { output.close() }
        }
    }

    private suspend fun housekeepingLoop() {
        while (scope.isActive && running.get()) {
            delay(HOUSEKEEPING_INTERVAL_MS)
            val now = SystemClock.elapsedRealtime()
            tcpSessions.values.toList()
                .filter { now - it.lastActivity > TCP_IDLE_TIMEOUT_MS }
                .forEach { it.finish() }
            udpSessions.values.toList()
                .filter { now - it.lastActivity > it.idleTimeoutMs }
                .forEach { it.finish() }
        }
    }

    private companion object {
        const val TAG = "ClumsyTunnel"
        const val HEADROOM = 80
        const val WRITE_QUEUE_SIZE = 2_048
        const val MAX_TCP_SESSIONS = 256
        const val MAX_UDP_SESSIONS = 256
        const val TCP_IDLE_TIMEOUT_MS = 120_000L
        const val HOUSEKEEPING_INTERVAL_MS = 10_000L
        const val MAX_DELAYED_PACKETS = 2_048
    }

    private class TokenBucket {
        private var nextFreeMs = 0L

        @Synchronized
        fun await(bytes: Int, kilobytesPerSecond: Int) {
            if (bytes <= 0 || kilobytesPerSecond <= 0) return
            val now = SystemClock.elapsedRealtime()
            if (nextFreeMs < now) nextFreeMs = now
            nextFreeMs += (bytes * 1_000L) / (kilobytesPerSecond.coerceAtLeast(1) * 1_024L)
            val wait = nextFreeMs - now
            if (wait > 0L) {
                try {
                    Thread.sleep(wait)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    }
}
