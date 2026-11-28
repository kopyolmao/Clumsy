// Portions adapted from xVanTuring/free-proxy (Apache-2.0).
package com.kopyolmao.clumsy.vpn.net

const val PROTO_ICMP = 1
const val PROTO_TCP = 6
const val PROTO_UDP = 17

class Ipv4Header(
    val headerLength: Int,
    val totalLength: Int,
    val protocol: Int,
    val sourceIp: Int,
    val destIp: Int,
) {
    val payloadLength: Int get() = totalLength - headerLength

    companion object {
        const val MIN_SIZE = 20

        fun parse(buffer: ByteArray, length: Int): Ipv4Header? {
            if (length < MIN_SIZE) return null
            val versionAndIhl = buffer.u8(0)
            if ((versionAndIhl ushr 4) != 4) return null

            val headerLength = (versionAndIhl and 0x0F) * 4
            if (headerLength < MIN_SIZE || headerLength > length) return null

            val totalLength = buffer.u16(2)
            if (totalLength < headerLength || totalLength > length) return null

            // Fragments are not reassembled; dropping is safer than forwarding a partial packet.
            val fragmentField = buffer.u16(6)
            if ((fragmentField and 0x2000) != 0 || (fragmentField and 0x1FFF) != 0) return null

            return Ipv4Header(
                headerLength = headerLength,
                totalLength = totalLength,
                protocol = buffer.u8(9),
                sourceIp = buffer.ipv4(12),
                destIp = buffer.ipv4(16),
            )
        }
    }
}

class TcpHeader(
    val sourcePort: Int,
    val destPort: Int,
    val sequence: Long,
    val acknowledgment: Long,
    val dataOffset: Int,
    val flags: Int,
    val window: Int,
) {
    val isFin: Boolean get() = (flags and FIN) != 0
    val isSyn: Boolean get() = (flags and SYN) != 0
    val isRst: Boolean get() = (flags and RST) != 0
    val isAck: Boolean get() = (flags and ACK) != 0

    override fun toString(): String = buildString {
        if (isSyn) append("SYN ")
        if (isAck) append("ACK ")
        if (isFin) append("FIN ")
        if (isRst) append("RST ")
        append("seq=").append(sequence).append(" ack=").append(acknowledgment)
    }

    companion object {
        const val MIN_SIZE = 20

        const val FIN = 0x01
        const val SYN = 0x02
        const val RST = 0x04
        const val PSH = 0x08
        const val ACK = 0x10
        const val URG = 0x20

        fun parse(buffer: ByteArray, offset: Int, length: Int): TcpHeader? {
            if (length < MIN_SIZE) return null
            val dataOffset = ((buffer.u8(offset + 12) ushr 4) and 0x0F) * 4
            if (dataOffset < MIN_SIZE || dataOffset > length) return null
            return TcpHeader(
                sourcePort = buffer.u16(offset),
                destPort = buffer.u16(offset + 2),
                sequence = buffer.u32(offset + 4),
                acknowledgment = buffer.u32(offset + 8),
                dataOffset = dataOffset,
                flags = buffer.u8(offset + 13),
                window = buffer.u16(offset + 14),
            )
        }
    }
}

class UdpHeader(
    val sourcePort: Int,
    val destPort: Int,
    val length: Int,
) {
    val payloadLength: Int get() = length - SIZE

    companion object {
        const val SIZE = 8

        fun parse(buffer: ByteArray, offset: Int, available: Int): UdpHeader? {
            if (available < SIZE) return null
            val length = buffer.u16(offset + 4)
            if (length < SIZE || length > available) return null
            return UdpHeader(
                sourcePort = buffer.u16(offset),
                destPort = buffer.u16(offset + 2),
                length = length,
            )
        }
    }
}
