package com.kopyolmao.clumsy.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficGateTest {

    @Test
    fun zeroLossAllowsEveryPacket() {
        val gate = TrafficGate()
        repeat(100) {
            assertTrue(gate.allowOutbound())
            assertTrue(gate.allowInbound())
        }
    }

    @Test
    fun fullLossDropsEveryPacket() {
        val gate = TrafficGate().apply {
            clientLossPercent = 100
            serverLossPercent = 100
        }
        repeat(100) {
            assertFalse(gate.allowOutbound())
            assertFalse(gate.allowInbound())
        }
    }

    @Test
    fun pauseDropsBothDirections() {
        val gate = TrafficGate().apply { paused = true }
        repeat(100) {
            assertFalse(gate.allowOutbound())
            assertFalse(gate.allowInbound())
        }
    }
}
