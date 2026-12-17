package com.example.linxlogger.notes

/**
 * Note categories (user 2026-12-17, sketch Cat1): optional, one per note; none = Other. [key] is what the
 * database and InfluxDB store (`category` field) — never rename a key. Only [BG_CHECK] has a value: the meter
 * (fingerstick or other) reading, stored as mg/dL like the readings.
 */
enum class NoteCategory(val key: String, val label: String) {
    BG_CHECK("bg_check", "BG check"),
    MEAL("meal", "Meal"),
    EXERCISE("exercise", "Exercise"),
    ALCOHOL("alcohol", "Alcohol"),
    SENSOR("sensor", "Sensor"),
    OTHER("other", "Other");

    companion object {
        fun of(key: String?): NoteCategory? = entries.firstOrNull { it.key == key }

        /** A meter value typed in mmol/L ("9.4" or "9,4"), null when empty or outside 1.0–33.3. */
        fun parseMmol(s: String): Double? =
            s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..33.3 }
    }
}
