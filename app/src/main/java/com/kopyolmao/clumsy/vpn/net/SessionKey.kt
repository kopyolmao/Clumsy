// Portions adapted from xVanTuring/free-proxy (Apache-2.0).
package com.kopyolmao.clumsy.vpn.net

data class SessionKey(
    val sourceIp: Int,
    val sourcePort: Int,
    val destIp: Int,
    val destPort: Int,
) {
    override fun toString(): String =
        "${sourceIp.toIpv4String()}:$sourcePort -> ${destIp.toIpv4String()}:$destPort"
}

internal fun seqLessThan(a: Long, b: Long): Boolean = (a - b).toInt() < 0

internal fun seqLessOrEqual(a: Long, b: Long): Boolean = (a - b).toInt() <= 0

internal fun seqAdvance(seq: Long, delta: Int): Long = (seq + delta) and 0xFFFFFFFFL
