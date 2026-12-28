package com.rt950pro.transport.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdaptivePacerTest {
    @Test
    fun `adaptive pacer speeds up on clean writes and backs off on error`() {
        val pacer = AdaptivePacer(
            basePaceMs = 25L,
            minPaceMs = 8L,
            maxPaceMs = 60L,
            enabled = true,
            successesPerStep = 4,
            stepDownMs = 5L,
            backoffMs = 20L,
        )
        assertEquals(25L, pacer.currentPaceMs)

        repeat(4) { pacer.onSuccess() }
        assertEquals(20L, pacer.currentPaceMs)

        repeat(20) { pacer.onSuccess() }
        assertEquals(8L, pacer.currentPaceMs) // clamped at minPaceMs

        pacer.onError()
        assertEquals(28L, pacer.currentPaceMs)

        repeat(5) { pacer.onError() }
        assertEquals(60L, pacer.currentPaceMs) // clamped at maxPaceMs

        pacer.reset()
        assertEquals(25L, pacer.currentPaceMs)
    }

    @Test
    fun `disabled adaptive pacer stays constant at basePaceMs`() {
        val pacer = AdaptivePacer(basePaceMs = 25L, enabled = false)
        repeat(20) { pacer.onSuccess() }
        assertEquals(25L, pacer.currentPaceMs)
        pacer.onError()
        assertEquals(25L, pacer.currentPaceMs)
    }

    @Test
    fun `pacing profile can switch between safe and fast baud rates`() {
        val pacer = AdaptivePacer(basePaceMs = 25L, minPaceMs = 8L, maxPaceMs = 60L)
        pacer.configure(basePaceMs = 8L, minPaceMs = 2L, maxPaceMs = 60L)
        assertEquals(8L, pacer.currentPaceMs)
        repeat(24) { pacer.onSuccess() }
        assertEquals(2L, pacer.currentPaceMs)

        pacer.configure(basePaceMs = 25L, minPaceMs = 8L, maxPaceMs = 60L)
        assertEquals(25L, pacer.currentPaceMs)
        repeat(24) { pacer.onSuccess() }
        assertTrue(pacer.currentPaceMs >= 8L)
    }

    @Test
    fun `BLE radio filter matches FFE0, FF31 flag, and radio names`() {
        assertTrue(matchesRadioBleFilter(null, listOf("0000ffe0-0000-1000-8000-00805f9b34fb")))
        assertFalse(matchesRadioBleFilter(null, listOf("0000ff31-0000-1000-8000-00805f9b34fb"), includeFf31 = false))
        assertTrue(matchesRadioBleFilter(null, listOf("0000ff31-0000-1000-8000-00805f9b34fb"), includeFf31 = true))
        assertTrue(matchesRadioBleFilter("Radtel RT-950 Pro", emptyList()))
        assertTrue(matchesRadioBleFilter("WALKIE-TALKIE", emptyList()))
        assertTrue(matchesRadioBleFilter("Walkie Talkie", emptyList()))
        assertFalse(matchesRadioBleFilter("SmartWatch-123", listOf("0000180d-0000-1000-8000-00805f9b34fb")))
    }
}
