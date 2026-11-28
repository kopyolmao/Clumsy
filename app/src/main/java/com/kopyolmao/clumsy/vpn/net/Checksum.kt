// Portions adapted from xVanTuring/free-proxy (Apache-2.0).
package com.kopyolmao.clumsy.vpn.net

/** RFC 1071 one's-complement checksum. */
object Checksum {

    fun compute(data: ByteArray, offset: Int, length: Int, initial: Long = 0L): Int {
        var sum = initial
        var index = offset
        val end = offset + length
        while (index + 1 < end) {
            sum += data.u16(index)
            index += 2
        }
        if (index < end) sum += data.u8(index) shl 8
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFF) + (sum ushr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun pseudoHeaderSum(sourceIp: Int, destIp: Int, protocol: Int, transportLength: Int): Long {
        var sum = 0L
        sum += ((sourceIp ushr 16) and 0xFFFF).toLong()
        sum += (sourceIp and 0xFFFF).toLong()
        sum += ((destIp ushr 16) and 0xFFFF).toLong()
        sum += (destIp and 0xFFFF).toLong()
        sum += protocol.toLong()
        sum += transportLength.toLong()
        return sum
    }
}
