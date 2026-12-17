package com.example.linxlogger.wear

import com.example.linxlogger.wear.FaceStatus.Reason
import com.example.linxlogger.wear.FaceStatus.Shown
import com.example.linxlogger.wear.FaceStatus.Tag
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class FaceStatusTest {
    private val t = 1_797_500_000_000L
    private val min = 60_000L
    private fun d(status: Int = WatchStatus.OK, at: Long? = null, text: String = "11.8↗") = WatchData(text, t, mmol = 11.8, status = status, statusAtMillis = at)

    @Test fun freshShowsNothing() {
        assertEquals(Shown(FaceStatus.NONE), FaceStatus.of(d(), t + 2 * min, true))
    }

    @Test fun lateGreysTheValueAndSaysWaiting() {
        assertEquals(Shown(FaceStatus.REASON, reason = Reason.Text("Waiting for the next reading")), FaceStatus.of(d(), t + 9 * min, true))
    }

    @Test fun oldGetsTheAgeTagAndTheReason() {
        assertEquals(Shown(FaceStatus.OLD, Tag.Age(t), Reason.Text("No new reading")), FaceStatus.of(d(), t + 32 * min, true))
        assertEquals(Reason.Text("Sensor out of reach of the phone"), FaceStatus.of(d(WatchStatus.SENSOR_LOST), t + 32 * min, true).reason)
        assertEquals(Reason.Text("Phone out of reach"), FaceStatus.of(d(WatchStatus.SENSOR_LOST), t + 32 * min, false).reason)
        assertEquals(Reason.Text("Bluetooth is off on the phone"), FaceStatus.of(d(WatchStatus.BT_OFF), t + 20 * min, true).reason)
        assertEquals(Reason.Text("Monitoring stopped on the phone"), FaceStatus.of(d(WatchStatus.STOPPED), t + 20 * min, true).reason)
    }

    @Test fun aProblemIsShownEvenWhileTheValueIsFresh() {
        assertEquals(Shown(FaceStatus.REASON, reason = Reason.Text("Sensor out of reach of the phone")),
            FaceStatus.of(d(WatchStatus.SENSOR_LOST), t + min, true))
        // a short Bluetooth gap to the phone right after a reading isn't worth a word
        assertEquals(Shown(FaceStatus.NONE), FaceStatus.of(d(), t + min, false))
    }

    @Test fun sessionEndedIsRedAtOnce() {
        val s = FaceStatus.of(d(WatchStatus.ENDED, t), t + min, true)
        assertEquals(Shown(FaceStatus.ENDED, Tag.Fixed("SENSOR ENDED"), Reason.Text("Replace the sensor")), s)
    }

    @Test fun newSensorWarmingUpCountsDownToTheFirstReading() {
        val due = t + 38 * min
        val w = WatchData("--", 0, status = WatchStatus.WARMING_UP, statusAtMillis = due)
        val s = FaceStatus.of(w, t, true, ZoneOffset.UTC)
        assertEquals(FaceStatus.NEW_SENSOR, s.code)
        assertEquals(Tag.Fixed("Warming up"), s.tag)
        assertEquals(Reason.FirstReading("${java.time.Instant.ofEpochMilli(due).atZone(ZoneOffset.UTC).toLocalTime().toString().take(5)}", due), s.reason)
        assertEquals(Reason.Text("Done, first reading any moment"), FaceStatus.of(w, due + min, true).reason)
        assertEquals(listOf(due), FaceStatus.changesAt(w, t))
        assertEquals(Tag.Fixed("New sensor"), FaceStatus.of(WatchData("--", 0, status = WatchStatus.NOT_STARTED), t, true).tag)
    }

    @Test fun nothingReceived() {
        assertEquals(Reason.Text("Waiting for the phone"), FaceStatus.of(WatchData(null, 0), t, true).reason)
        assertEquals(Reason.Text("Phone out of reach"), FaceStatus.of(WatchData(null, 0), t, false).reason)
    }

    @Test fun switchesAtFiveAndFifteenMinutes() {
        assertEquals(listOf(t + 5 * min, t + 15 * min), FaceStatus.changesAt(d(), t + min))
        assertEquals(listOf(t + 15 * min), FaceStatus.changesAt(d(), t + 6 * min))
    }

    @Test fun ageAndCountdownTexts() {
        assertEquals("32m old", FaceStatus.ageText(t, t + 32 * min + 30_000L))
        assertEquals("1h 05m old", FaceStatus.ageText(t, t + 65 * min))
        assertEquals("in 38m", FaceStatus.inMinutes(t + 38 * min, t))
        assertEquals("in 1m", FaceStatus.inMinutes(t + 10_000L, t))
    }
}
