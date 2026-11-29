// Portions adapted from xVanTuring/free-proxy (Apache-2.0).
package com.kopyolmao.clumsy.vpn

import android.os.SystemClock
import android.util.Log
import com.kopyolmao.clumsy.vpn.net.PacketBuilder
import com.kopyolmao.clumsy.vpn.net.SessionKey
import com.kopyolmao.clumsy.vpn.net.toInetAddress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

/** One UDP four-tuple forwarded through a protected, unconnected datagram socket. */
class UdpSession(
    private val key: SessionKey,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val protector: SocketProtector,
    private val tun: TunWriter,
    private val onFinished: (SessionKey) -> Unit,
) {

    private val destination = InetSocketAddress(key.destIp.toInetAddress(), key.destPort)

    private val closed = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var socket: DatagramSocket? = null

    @Volatile
    var lastActivity: Long = SystemClock.elapsedRealtime()
        private set

    val idleTimeoutMs: Long = if (key.destPort == DNS_PORT) DNS_IDLE_MS else UDP_IDLE_MS

    fun send(payload: ByteArray) {
        lastActivity = SystemClock.elapsedRealtime()
        val active = ensureSocket() ?: return
        try {
            active.send(DatagramPacket(payload, payload.size, destination))
        } catch (e: Exception) {
            Log.d(TAG, "UDP send failed $key: ${e.message}")
            finish()
        }
    }

    private fun ensureSocket(): DatagramSocket? {
        socket?.let { return it }
        synchronized(lock) {
            socket?.let { return it }
            val created = try {
                DatagramSocket()
            } catch (e: Exception) {
                Log.d(TAG, "UDP socket failed $key: ${e.message}")
                finish()
                return null
            }
            if (!protector.protect(created)) {
                created.close()
                finish()
                return null
            }
            runCatching { created.receiveBufferSize = 1 shl 20 }
            // Deliberately unconnected: some UDP servers reply from a different source port.
            socket = created
            scope.launch(ioDispatcher) { receiveLoop(created) }
            return created
        }
    }

    private fun receiveLoop(active: DatagramSocket) {
        val buffer = ByteArray(MAX_DATAGRAM)
        val packet = DatagramPacket(buffer, buffer.size)
        try {
            while (!closed.get()) {
                packet.setData(buffer, 0, buffer.size)
                active.receive(packet)
                lastActivity = SystemClock.elapsedRealtime()
                if (packet.length <= 0) continue
                writeBackToTun(buffer, packet.length, packet.address, packet.port)
            }
        } catch (e: Exception) {
            if (!closed.get()) Log.d(TAG, "UDP receive ended $key: ${e.message}")
        } finally {
            finish()
        }
    }

    private fun writeBackToTun(
        payload: ByteArray,
        length: Int,
        sourceAddress: InetAddress?,
        sourcePort: Int,
    ) {
        val sourceIp = sourceAddress?.toIpv4Int() ?: key.destIp
        val source = if (sourcePort in 1..65535) sourcePort else key.destPort
        val output = ByteArray(28 + length)
        val size = PacketBuilder.writeUdp(
            output = output,
            sourceIp = sourceIp,
            sourcePort = source,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            payload = payload,
            payloadOffset = 0,
            payloadLength = length,
        )
        tun.enqueue(output, size)
    }

    private fun InetAddress.toIpv4Int(): Int? {
        val bytes = address
        if (bytes.size != 4) return null
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }

    fun finish() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket?.close() }
        onFinished(key)
    }

    private companion object {
        const val TAG = "ClumsyUdp"
        const val DNS_PORT = 53
        const val DNS_IDLE_MS = 30_000L
        const val MAX_DATAGRAM = 65507
        const val UDP_IDLE_MS = 300_000L
    }
}
