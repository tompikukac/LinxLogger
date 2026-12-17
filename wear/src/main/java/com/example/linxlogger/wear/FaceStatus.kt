package com.example.linxlogger.wear

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The phone's monitoring state (phone `watch/WatchText.kt` › WatchStatus — keep the codes in step). */
object WatchStatus {
    const val OK = 0
    const val SENSOR_LOST = 1
    const val BT_OFF = 2
    const val STOPPED = 3
    const val ERROR = 4
    const val ENDED = 5
    const val WARMING_UP = 6
    const val NOT_STARTED = 7
}

/**
 * What the LinxLogger face shows when the glucose value is old or missing (sketches S1–S6, 2026-12-17). The last
 * value always stays; [StatusComplication] draws over it: from 5 min a dark veil (the value looks grey) and a reason
 * line; from 15 min an amber "32m old" tag; session ended ⇒ a red "SENSOR ENDED" tag; a new sensor ⇒ "Warming up" /
 * "New sensor" in place of the value. Pure, unit-tested.
 */
object FaceStatus {
    const val LATE_MS = 5 * 60_000L          // like the phone, which greys a value older than 5 min
    const val OLD_MS = WatchData.VALID_MS    // 15 min: the age tag; change, average and graph expire then too

    /** Codes of the status complication's value — the face picks its drawing by them (make_watchface.py). */
    const val NONE = 0
    const val REASON = 1       // veil over the value + reason line
    const val OLD = 2          // darker veil (value and change) + amber age tag + reason
    const val ENDED = 3        // darker veil + red "SENSOR ENDED" tag + reason
    const val NEW_SENSOR = 4   // the value covered, big text in its place + reason

    sealed class Tag {
        /** "32m old" — counted up by the watch from [sinceMillis]. */
        data class Age(val sinceMillis: Long) : Tag()
        data class Fixed(val text: String) : Tag()
    }

    sealed class Reason {
        data class Text(val text: String) : Reason()
        /** "First reading 13:45 · in 38m" — counted down by the watch to [atMillis]. */
        data class FirstReading(val clock: String, val atMillis: Long) : Reason()
    }

    data class Shown(val code: Int, val tag: Tag? = null, val reason: Reason? = null)

    fun newSensor(d: WatchData) = d.status == WatchStatus.WARMING_UP || d.status == WatchStatus.NOT_STARTED

    /** "32m old", "1h 05m old" — the age tag's text at [nowMillis] (the picture is redrawn at least every 5 min). */
    fun ageText(sinceMillis: Long, nowMillis: Long): String {
        val min = ((nowMillis - sinceMillis) / 60_000L).coerceAtLeast(0)
        return if (min < 60) "${min}m old" else "${min / 60}h ${"%02d".format(min % 60)}m old"
    }

    /** "in 38m" until the first reading is due (rounded up, never "in 0m" too early). */
    fun inMinutes(atMillis: Long, nowMillis: Long) = "in ${((atMillis - nowMillis + 59_999L) / 60_000L).coerceAtLeast(1)}m"

    fun of(d: WatchData, nowMillis: Long, phoneReachable: Boolean, zone: ZoneId = ZoneId.systemDefault()): Shown {
        when (d.status) {
            WatchStatus.WARMING_UP -> {
                val at = d.statusAtMillis ?: return Shown(NEW_SENSOR, Tag.Fixed("Warming up"))
                return if (nowMillis < at) Shown(NEW_SENSOR, Tag.Fixed("Warming up"), Reason.FirstReading(clock(at, zone), at))
                else Shown(NEW_SENSOR, Tag.Fixed("Warming up"), Reason.Text("Done, first reading any moment"))
            }
            WatchStatus.NOT_STARTED -> return Shown(NEW_SENSOR, Tag.Fixed("New sensor"), Reason.Text("Start it in the Linx app"))
            WatchStatus.ENDED -> return Shown(ENDED, Tag.Fixed("SENSOR ENDED"), Reason.Text("Replace the sensor"))
        }
        if (!d.hasReading) {
            return if (!phoneReachable) Shown(REASON, reason = Reason.Text("Phone out of reach"))
            else Shown(REASON, reason = Reason.Text("Waiting for the phone"))
        }
        val age = nowMillis - d.timeMillis
        val problem = when {
            !phoneReachable && age >= LATE_MS -> "Phone out of reach"
            d.status == WatchStatus.SENSOR_LOST -> "Sensor out of reach of the phone"
            d.status == WatchStatus.BT_OFF -> "Bluetooth is off on the phone"
            d.status == WatchStatus.STOPPED -> "Monitoring stopped on the phone"
            d.status == WatchStatus.ERROR -> "Phone can't read the sensor"
            else -> null
        }
        return when {
            age >= OLD_MS -> Shown(OLD, Tag.Age(d.timeMillis), Reason.Text(problem ?: "No new reading"))
            age >= LATE_MS -> Shown(REASON, reason = Reason.Text(problem ?: "Waiting for the next reading"))
            problem != null -> Shown(REASON, reason = Reason.Text(problem))
            else -> Shown(NONE)
        }
    }

    /** When [of] can change by time alone (5 / 15 min after the reading, the warm-up's end), after [nowMillis]. */
    fun changesAt(d: WatchData, nowMillis: Long): List<Long> {
        val times = mutableListOf<Long>()
        if (d.status == WatchStatus.WARMING_UP) d.statusAtMillis?.let(times::add)
        if (d.hasReading) { times += d.timeMillis + LATE_MS; times += d.timeMillis + OLD_MS }
        return times.filter { it > nowMillis }.sorted()
    }

    private fun clock(millis: Long, zone: ZoneId) =
        DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(millis).atZone(zone))
}
