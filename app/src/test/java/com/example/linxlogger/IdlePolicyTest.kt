package com.example.linxlogger

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.device.DeviceSelection
import com.example.linxlogger.device.IdlePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdlePolicyTest {

    private val day = 24 * 3_600_000L
    private val now = 1_800_000_000_000L
    private val ended = BleState.SessionEnded(stoppedEarly = false, endedAtMillis = now - 8 * day)

    private val oldSensor = CgmDevice("11:11:11:11:11:11", "LinX-OLD")
    private val newSensor = CgmDevice("22:22:22:22:22:22", "LinX-NEW")
    private fun cand(d: CgmDevice, connected: Boolean = false) =
        DeviceCandidate(d, bonded = true, connectedNow = connected, rssi = null, looksLikeCgm = DeviceSelection.isLinxName(d.name))

    @Test fun lastSeenIsTheNewestOfReadingAndSessionEnd() {
        assertEquals(now - day, IdlePolicy.lastSeen(now - 2 * day, now - day))
        assertEquals(now - day, IdlePolicy.lastSeen(now - day, null))
        assertNull(IdlePolicy.lastSeen(null, null))
    }

    @Test fun pausesAfterTheThresholdOnly() {
        assertFalse(IdlePolicy.shouldPause(ended, now - 7 * day + 1, now, 7))
        assertTrue(IdlePolicy.shouldPause(ended, now - 7 * day, now, 7))
        assertTrue(IdlePolicy.shouldPause(ended, now - 2 * day, now, 1))
    }

    @Test fun pausesWhenTheLinkIsLostForLong() =
        assertTrue(IdlePolicy.shouldPause(BleState.WaitingForSensor(3), now - 10 * day, now, 7))

    @Test fun neverPausesWhileConnectedOffOrUnknown() {
        val old = now - 30 * day
        for (st in listOf(BleState.Ready, BleState.Connecting, BleState.BluetoothOff, BleState.Disconnected, BleState.Error("x")))
            assertFalse(st.toString(), IdlePolicy.shouldPause(st, old, now, 7))
        assertFalse(IdlePolicy.shouldPause(ended, null, now, 7))   // nothing recorded yet
    }

    @Test fun thresholdIsClamped() {
        assertEquals(1, IdlePolicy.clampDays(0))
        assertEquals(30, IdlePolicy.clampDays(99))
        assertTrue(IdlePolicy.shouldPause(ended, now - 30 * day, now, 365))
    }

    @Test fun resumesWithANewSensorTheLinxAppConnected() =
        assertEquals(newSensor, IdlePolicy.resumeWith(oldSensor, listOf(cand(oldSensor), cand(newSensor, connected = true)), now - day, now))

    @Test fun staysPausedWithoutAConnectedSensor() {
        assertNull(IdlePolicy.resumeWith(oldSensor, listOf(cand(oldSensor), cand(newSensor)), now - day, now))
        assertNull(IdlePolicy.resumeWith(oldSensor, emptyList(), null, now))
    }

    @Test fun theOldFinishedSensorDoesNotResume() =
        assertNull(IdlePolicy.resumeWith(oldSensor, listOf(cand(oldSensor, connected = true)), now - day, now))

    @Test fun theSavedSensorResumesWhileItsSessionRuns() {
        assertEquals(oldSensor, IdlePolicy.resumeWith(oldSensor, listOf(cand(oldSensor, connected = true)), now + day, now))
        assertEquals(oldSensor, IdlePolicy.resumeWith(oldSensor, listOf(cand(oldSensor, connected = true)), null, now))
    }

    @Test fun withoutASavedSensorTheConnectedOneIsUsed() =
        assertEquals(newSensor, IdlePolicy.resumeWith(null, listOf(cand(newSensor, connected = true)), null, now))
}
