package com.example.linxlogger

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.SensorPhase
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.ble.SessionStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SensorPhaseTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private val start = java.time.ZonedDateTime.of(2026, 12, 10, 19, 16, 44, 0, zone).toInstant().toEpochMilli()
    private val session = SessionInfo(SessionStart(start), runTimeHours = 360)
    private val min = 60_000L

    @Test fun warmingUpUntilTheFirstReadingOfTheSession() {
        val now = start + 20 * min
        assertTrue(SensorPhase.isWarmingUp(BleState.Ready, session, lastReadingMillis = null, nowMillis = now))
        // The old sensor's last reading is before the new start ⇒ still warming up.
        assertTrue(SensorPhase.isWarmingUp(BleState.Ready, session, start - 70 * min, now))
        // A reading of this session ⇒ done.
        assertFalse(SensorPhase.isWarmingUp(BleState.Ready, session, start + 15 * min, now))
    }

    @Test fun onlyWhileConnectedAndOnlyForARecentStart() {
        val now = start + 20 * min
        assertFalse(SensorPhase.isWarmingUp(BleState.WaitingForSensor(), session, null, now))
        assertFalse(SensorPhase.isWarmingUp(BleState.SensorNotStarted, null, null, now))
        assertFalse(SensorPhase.isWarmingUp(BleState.Ready, null, null, now))
        // A running sensor on a fresh install (no readings yet) isn't "warming up".
        assertFalse(SensorPhase.isWarmingUp(BleState.Ready, session, null, start + SensorPhase.WARM_UP_MAX_MS + 1))
    }

    @Test fun warmUpText() {
        // 1-hour warm-up: started 19:16:44 ⇒ first reading around 20:16.
        assertEquals("Sensor warming up — first reading around 20:16 (in 48 min)", SensorPhase.warmUpText(start, start + 12 * min + 30_000, zone))
        assertEquals("Sensor warming up — first reading around 20:16 (in 1 min)", SensorPhase.warmUpText(start, start + 59 * min + 30_000, zone))
        assertEquals("Warm-up finished at 20:16, waiting for the first reading", SensorPhase.warmUpText(start, start + 65 * min, zone))
    }
}
