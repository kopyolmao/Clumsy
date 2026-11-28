package com.kopyolmao.clumsy.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficGateTest {

    private val gate = TrafficGate()

    @Test
    fun idlePassesEveryPacketEvenAtFullLoss() {
        gate.clientLossPercent = 100
        gate.serverLossPercent = 100
        gate.filtering = false
        repeat(100) {
            assertTrue(gate.allowOutbound())
            assertTrue(gate.allowInbound())
        }
    }

    @Test
    fun zeroLossAllowsEveryPacket() {
        gate.filtering = true
        repeat(100) {
            assertTrue(gate.allowOutbound())
            assertTrue(gate.allowInbound())
        }
    }

    @Test
    fun nonDropModeIgnoresLossPercentages() {
        gate.apply {
            mode = com.kopyolmao.clumsy.data.EffectMode.LAG
            filtering = true
            clientLossPercent = 100
            serverLossPercent = 100
        }
        repeat(100) {
            assertTrue(gate.allowOutbound())
            assertTrue(gate.allowInbound())
        }
    }

    @Test
    fun clientBlockOnlyDropsOutbound() {
        gate.blockClient = true
        repeat(100) {
            assertFalse(gate.allowOutbound())
            assertTrue(gate.allowInbound())
        }
    }

    @Test
    fun fullLossDropsEveryPacketWhileFiltering() {
        gate.apply {
            clientLossPercent = 100
            serverLossPercent = 100
            filtering = true
        }
        repeat(100) {
            assertFalse(gate.allowOutbound())
            assertFalse(gate.allowInbound())
        }
    }
}
