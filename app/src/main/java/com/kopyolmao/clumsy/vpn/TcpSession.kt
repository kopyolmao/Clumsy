// Portions adapted from xVanTuring/free-proxy (Apache-2.0).
package com.kopyolmao.clumsy.vpn

import android.os.SystemClock
import android.util.Log
import com.kopyolmao.clumsy.vpn.net.PacketBuilder
import com.kopyolmao.clumsy.vpn.net.SessionKey
import com.kopyolmao.clumsy.vpn.net.TcpHeader
import com.kopyolmao.clumsy.vpn.net.seqAdvance
import com.kopyolmao.clumsy.vpn.net.seqLessOrEqual
import com.kopyolmao.clumsy.vpn.net.seqLessThan
import com.kopyolmao.clumsy.vpn.net.toInetAddress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * User-space TCP endpoint for one connection. To the local kernel this object is the
 * remote server; real bytes travel through a protected socket.
 */
class TcpSession(
    private val key: SessionKey,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val directClient: DirectClient,
    private val tun: TunWriter,
    mtu: Int,
    private val retransmitTimeoutMs: () -> Long,
    private val onFinished: (SessionKey) -> Unit,
) {

    private enum class State { CONNECTING, ESTABLISHED, CLOSED }

    private val mss = (mtu - IPV4_TCP_HEADER_SIZE).coerceIn(536, 1460)
    private val lock = Object()
    private val outputBuffer = ByteArray(mtu + 80)
    private val closed = AtomicBoolean(false)

    private val upstream = Channel<ByteArray>(capacity = UPSTREAM_QUEUE_SIZE)

    @Volatile
    private var state = State.CONNECTING

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var job: Job? = null

    @Volatile
    private var retransmitJob: Job? = null

    @Volatile
    var lastActivity: Long = SystemClock.elapsedRealtime()
        private set

    private val initialSequence = Random.nextLong(0, 0xFFFF_FFFFL)
    private var sendUnacked = initialSequence
    private var sendNext = initialSequence
    private var peerWindow = 65535
    private val retransmitQueue = ArrayDeque<Segment>()
    private var finSent = false

    private var receiveNext = 0L
    private var pendingUpstreamBytes = 0
    private var upstreamClosed = false

    private class Segment(val sequence: Long, val data: ByteArray)

    fun open(syn: TcpHeader) {
        synchronized(lock) {
            receiveNext = seqAdvance(syn.sequence, 1)
            peerWindow = syn.window
        }
        job = scope.launch(ioDispatcher) {
            val connected = try {
                directClient.connectTcp(key.destIp.toInetAddress(), key.destPort)
            } catch (e: Exception) {
                Log.d(TAG, "Connect failed $key: ${e.message}")
                sendReset()
                finish()
                return@launch
            }

            val accepted = synchronized(lock) {
                if (state != State.CONNECTING) {
                    false
                } else {
                    socket = connected
                    state = State.ESTABLISHED
                    sendSynAck()
                    true
                }
            }
            if (!accepted) {
                runCatching { connected.close() }
                return@launch
            }

            startRetransmitLoop()
            launch(ioDispatcher) { pumpUpstream(connected) }
            pumpDownstream(connected)
        }
    }

    fun onPacket(header: TcpHeader, buffer: ByteArray, payloadOffset: Int, payloadLength: Int) {
        lastActivity = SystemClock.elapsedRealtime()

        if (header.isRst) {
            finish()
            return
        }

        synchronized(lock) {
            peerWindow = header.window
            if (header.isAck) releaseAcknowledged(header.acknowledgment)
            lock.notifyAll()
        }

        if (header.isSyn) {
            synchronized(lock) {
                if (state == State.ESTABLISHED) sendSynAck()
            }
            return
        }

        if (state == State.CLOSED) {
            sendReset()
            return
        }

        val accepted = if (payloadLength > 0) {
            acceptData(header.sequence, buffer, payloadOffset, payloadLength)
        } else {
            0
        }

        if (header.isFin) {
            acceptFin(seqAdvance(header.sequence, accepted))
        }
    }

    private fun acceptData(sequence: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val chunk = synchronized(lock) {
            when {
                sequence == receiveNext -> buffer.copyOfRange(offset, offset + length)
                else -> {
                    sendAck()
                    return 0
                }
            }
        }

        if (!upstream.trySend(chunk).isSuccess) {
            synchronized(lock) { sendAck() }
            return 0
        }
        synchronized(lock) {
            receiveNext = seqAdvance(receiveNext, length)
            pendingUpstreamBytes += length
            sendAck()
        }
        return length
    }

    private fun acceptFin(finSequence: Long) {
        synchronized(lock) {
            if (upstreamClosed) {
                sendAck()
                return
            }
            if (finSequence != receiveNext) return
            receiveNext = seqAdvance(receiveNext, 1)
            upstreamClosed = true
            sendAck()
        }
        upstream.close()
    }

    private suspend fun pumpUpstream(socket: Socket) {
        try {
            val output = socket.getOutputStream()
            for (chunk in upstream) {
                output.write(chunk)
                output.flush()
                synchronized(lock) {
                    val before = advertisedWindow()
                    pendingUpstreamBytes = max(0, pendingUpstreamBytes - chunk.size)
                    if (state == State.ESTABLISHED && before < mss && advertisedWindow() >= mss) {
                        sendAck()
                    }
                }
            }
            runCatching { socket.shutdownOutput() }
        } catch (e: Exception) {
            Log.d(TAG, "Upstream ended $key: ${e.message}")
            finish()
        }
    }

    private fun pumpDownstream(socket: Socket) {
        try {
            val input = socket.getInputStream()
            val buffer = ByteArray(mss)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                sendData(buffer, read)
            }
            sendFin()
        } catch (e: Exception) {
            Log.d(TAG, "Downstream ended $key: ${e.message}")
            if (state == State.ESTABLISHED) sendReset()
            finish()
        }
    }

    private fun sendData(data: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val chunk = min(mss, length - offset)
            if (!awaitSendWindow(chunk)) throw IOException("Session closed")
            synchronized(lock) {
                if (state != State.ESTABLISHED) throw IOException("Session closed")
                val sequence = sendNext
                val size = PacketBuilder.writeTcp(
                    output = outputBuffer,
                    sourceIp = key.destIp,
                    sourcePort = key.destPort,
                    destIp = key.sourceIp,
                    destPort = key.sourcePort,
                    sequence = sequence,
                    acknowledgment = receiveNext,
                    flags = TcpHeader.ACK or TcpHeader.PSH,
                    window = advertisedWindow(),
                    payload = data,
                    payloadOffset = offset,
                    payloadLength = chunk,
                )
                tun.enqueue(outputBuffer, size)
                sendNext = seqAdvance(sequence, chunk)
                retransmitQueue.addLast(Segment(sequence, data.copyOfRange(offset, offset + chunk)))
            }
            offset += chunk
        }
    }

    private fun awaitSendWindow(needed: Int): Boolean {
        synchronized(lock) {
            var lastRetransmit = SystemClock.elapsedRealtime()
            while (state == State.ESTABLISHED) {
                val inflight = (sendNext - sendUnacked).toInt()
                val allowed = min(max(peerWindow, mss), MAX_INFLIGHT)
                if (inflight + needed <= allowed) return true

                lock.wait(WINDOW_POLL_MS)
                val now = SystemClock.elapsedRealtime()
                if (now - lastRetransmit >= retransmitTimeoutMs()) {
                    retransmitUnacknowledged()
                    lastRetransmit = now
                }
            }
            return false
        }
    }

    /**
     * Simulated loss means the app may never ACK a data segment. Retransmit the oldest
     * unacknowledged segment so dropped inbound packets recover like a real link.
     */
    private fun startRetransmitLoop() {
        retransmitJob = scope.launch(ioDispatcher) {
            while (isActive && !closed.get()) {
                delay(retransmitTimeoutMs())
                synchronized(lock) {
                    if (state == State.ESTABLISHED) retransmitUnacknowledged()
                }
            }
        }
    }

    private fun sendSynAck() {
        val size = PacketBuilder.writeTcp(
            output = outputBuffer,
            sourceIp = key.destIp,
            sourcePort = key.destPort,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            sequence = initialSequence,
            acknowledgment = receiveNext,
            flags = TcpHeader.SYN or TcpHeader.ACK,
            window = advertisedWindow(),
            mss = mss,
        )
        tun.enqueue(outputBuffer, size)
        if (sendNext == initialSequence) sendNext = seqAdvance(initialSequence, 1)
    }

    private fun sendAck() {
        val size = PacketBuilder.writeTcp(
            output = outputBuffer,
            sourceIp = key.destIp,
            sourcePort = key.destPort,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            sequence = sendNext,
            acknowledgment = receiveNext,
            flags = TcpHeader.ACK,
            window = advertisedWindow(),
        )
        tun.enqueue(outputBuffer, size)
    }

    private fun sendFin() {
        synchronized(lock) {
            if (finSent || state != State.ESTABLISHED) return
            finSent = true
            val size = PacketBuilder.writeTcp(
                output = outputBuffer,
                sourceIp = key.destIp,
                sourcePort = key.destPort,
                destIp = key.sourceIp,
                destPort = key.sourcePort,
                sequence = sendNext,
                acknowledgment = receiveNext,
                flags = TcpHeader.FIN or TcpHeader.ACK,
                window = advertisedWindow(),
            )
            tun.enqueue(outputBuffer, size)
            sendNext = seqAdvance(sendNext, 1)
        }
    }

    private fun sendReset() {
        val buffer = ByteArray(IPV4_TCP_HEADER_SIZE)
        val size = synchronized(lock) {
            PacketBuilder.writeTcp(
                output = buffer,
                sourceIp = key.destIp,
                sourcePort = key.destPort,
                destIp = key.sourceIp,
                destPort = key.sourcePort,
                sequence = sendNext,
                acknowledgment = receiveNext,
                flags = TcpHeader.RST or TcpHeader.ACK,
                window = 0,
            )
        }
        tun.enqueue(buffer, size)
    }

    private fun retransmitUnacknowledged() {
        val first = retransmitQueue.firstOrNull() ?: return
        val size = PacketBuilder.writeTcp(
            output = outputBuffer,
            sourceIp = key.destIp,
            sourcePort = key.destPort,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            sequence = first.sequence,
            acknowledgment = receiveNext,
            flags = TcpHeader.ACK or TcpHeader.PSH,
            window = advertisedWindow(),
            payload = first.data,
            payloadOffset = 0,
            payloadLength = first.data.size,
        )
        tun.enqueue(outputBuffer, size)
    }

    private fun releaseAcknowledged(acknowledgment: Long) {
        if (!seqLessThan(sendUnacked, acknowledgment)) return
        if (!seqLessOrEqual(acknowledgment, sendNext)) return
        sendUnacked = acknowledgment
        while (true) {
            val segment = retransmitQueue.firstOrNull() ?: break
            val end = seqAdvance(segment.sequence, segment.data.size)
            if (seqLessOrEqual(end, acknowledgment)) retransmitQueue.removeFirst() else break
        }
    }

    private fun advertisedWindow(): Int =
        (RECEIVE_WINDOW - pendingUpstreamBytes).coerceIn(0, RECEIVE_WINDOW)

    fun finish() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(lock) {
            state = State.CLOSED
            lock.notifyAll()
        }
        upstream.close()
        runCatching { socket?.close() }
        job?.cancel()
        retransmitJob?.cancel()
        onFinished(key)
    }

    private companion object {
        const val TAG = "ClumsyTcp"
        const val IPV4_TCP_HEADER_SIZE = 40
        const val RECEIVE_WINDOW = 65535
        const val MAX_INFLIGHT = 65535
        const val UPSTREAM_QUEUE_SIZE = 64
        const val WINDOW_POLL_MS = 100L
    }
}
