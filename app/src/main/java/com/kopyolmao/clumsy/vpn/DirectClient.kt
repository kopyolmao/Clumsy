package com.kopyolmao.clumsy.vpn

import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

interface SocketProtector {
    fun protect(socket: Socket): Boolean
    fun protect(socket: DatagramSocket): Boolean
}

/** Opens protected sockets straight to the destination, bypassing the tunnel. */
class DirectClient(private val protector: SocketProtector) {

    @Throws(IOException::class)
    fun connectTcp(destination: InetAddress, port: Int): Socket {
        val socket = Socket()
        try {
            // bind() creates the fd that protect() needs.
            socket.bind(InetSocketAddress(0))
            if (!protector.protect(socket)) {
                throw IOException("Could not protect the tunnel socket")
            }
            socket.connect(InetSocketAddress(destination, port), CONNECT_TIMEOUT_MS)
            socket.tcpNoDelay = true
            return socket
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
    }
}
