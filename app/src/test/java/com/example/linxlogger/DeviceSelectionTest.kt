package com.example.linxlogger

import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.device.DeviceSelection
import com.example.linxlogger.device.SelectionReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSelectionTest {

    private val oldSensor = CgmDevice("11:11:11:11:11:11", "LinX-OLD")
    private val newSensor = CgmDevice("22:22:22:22:22:22", "LinX-NEW")
    private val camera = CgmDevice("33:33:33:33:33:33", "EOSR6m2")

    private fun cand(d: CgmDevice, bonded: Boolean = true, connected: Boolean = false) =
        DeviceCandidate(d, bonded, connected, rssi = null, looksLikeCgm = DeviceSelection.isLinxName(d.name))

    @Test fun savedDeviceIsUsed() {
        val s = DeviceSelection.choose(oldSensor, listOf(cand(oldSensor, connected = true)), null)!!
        assertEquals(oldSensor, s.device)
        assertEquals(SelectionReason.SAVED, s.reason)
    }

    @Test fun savedDeviceUsedEvenIfNothingConnected() {
        val s = DeviceSelection.choose(oldSensor, emptyList(), null)!!
        assertEquals(SelectionReason.SAVED, s.reason)
    }

    @Test fun sensorChangeSwitchesToConnectedOne() {
        val s = DeviceSelection.choose(
            oldSensor,
            listOf(cand(oldSensor), cand(newSensor, connected = true)),
            null
        )!!
        assertEquals(newSensor, s.device)
        assertEquals(SelectionReason.SENSOR_CHANGED, s.reason)
    }

    @Test fun firstRunPicksTheConnectedCgm() {
        val s = DeviceSelection.choose(
            null,
            listOf(cand(camera, connected = true), cand(oldSensor), cand(newSensor, connected = true)),
            null
        )!!
        assertEquals(newSensor, s.device)
        assertEquals(SelectionReason.ONLY_CONNECTED_CGM, s.reason)
    }

    @Test fun firstRunPicksTheOnlyBondedCgm() {
        val s = DeviceSelection.choose(null, listOf(cand(camera), cand(oldSensor)), null)!!
        assertEquals(SelectionReason.ONLY_BONDED_CGM, s.reason)
    }

    @Test fun ambiguousAsksTheUser() {
        assertNull(DeviceSelection.choose(null, listOf(cand(oldSensor), cand(newSensor)), null))
    }

    @Test fun unbondedCgmIsNeverChosen() {
        assertNull(DeviceSelection.choose(null, listOf(cand(newSensor, bonded = false, connected = true)), null))
    }

    @Test fun buildConfigFallbackOnlyWhenNothingElse() {
        val s = DeviceSelection.choose(null, emptyList(), "de:ad:be:ef:00:01")!!
        assertEquals("DE:AD:BE:EF:00:01", s.device.mac)
        assertEquals(SelectionReason.BUILD_CONFIG_FALLBACK, s.reason)
        assertNull(DeviceSelection.choose(null, emptyList(), DeviceSelection.PLACEHOLDER_MAC))
    }

    @Test fun linxNameMatching() {
        assertTrue(DeviceSelection.isLinxName("LinX-22222E74MU"))
        assertTrue(DeviceSelection.isLinxName("linx-abc"))
        assertFalse(DeviceSelection.isLinxName("Galaxy Watch4"))
        assertFalse(DeviceSelection.isLinxName(null))
    }
}
