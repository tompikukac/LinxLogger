package com.example.linxlogger

import com.example.linxlogger.stats.SensorTimeLeft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensorTimeLeftTest {
    private val now = 1_765_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private fun at(left: Long) = SensorTimeLeft.of(now + left, now)

    @Test fun days() {
        // Rounded up like the Linx app: 3 d 21 h shows as 4 days.
        assertEquals(SensorTimeLeft("4 days left", false), at(3 * day + 21 * hour))
        assertEquals(SensorTimeLeft("13 days left", false), at(12 * day + 20 * hour))
        assertEquals(SensorTimeLeft("2 days left", false), at(2 * day))
        assertEquals(SensorTimeLeft("2 days left", false), at(day + min))
        assertEquals(SensorTimeLeft("1 day left", false), at(day))
    }

    @Test fun hoursAndMinutesAreUrgent() {
        assertEquals(SensorTimeLeft("23 hrs left", true), at(day - min))
        assertEquals(SensorTimeLeft("3 hrs left", true), at(3 * hour + 40 * min))
        assertEquals(SensorTimeLeft("1 hr left", true), at(hour))
        assertEquals(SensorTimeLeft("40 min left", true), at(40 * min + 30_000))
        assertEquals(SensorTimeLeft("1 min left", true), at(20_000))
    }

    @Test fun endedAndUnknown() {
        assertEquals(SensorTimeLeft("Sensor ended", true), at(0))
        assertEquals(SensorTimeLeft("Sensor ended", true), at(-3 * hour))
        assertNull(SensorTimeLeft.of(null, now))
    }
}
