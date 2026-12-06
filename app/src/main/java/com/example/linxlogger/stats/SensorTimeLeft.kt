package com.example.linxlogger.stats

/**
 * Sensor time left as one short line on the glucose card (2026-12-06):
 * > 24 h: days **rounded up**, like the Linx app (3 d 21 h → "4 days left", user 2026-12-06;
 * 1 d 2 h → "2 days left"), exactly 24 h "1 day left"; < 24 h "3 hrs left" / "1 hr left",
 * < 1 h "40 min left", at/after the end "Sensor ended". [urgent] = the last 24 h (shown bold).
 */
data class SensorTimeLeft(val text: String, val urgent: Boolean) {
    companion object {
        private const val MIN = 60_000L
        private const val HOUR = 60 * MIN
        private const val DAY = 24 * HOUR

        /** Null when the session end isn't known. */
        fun of(endsAtMillis: Long?, nowMillis: Long): SensorTimeLeft? {
            val end = endsAtMillis ?: return null
            val left = end - nowMillis
            return when {
                left <= 0 -> SensorTimeLeft("Sensor ended", urgent = true)
                left >= DAY -> ((left + DAY - 1) / DAY).let {
                    SensorTimeLeft(if (it == 1L) "1 day left" else "$it days left", urgent = false)
                }
                left >= HOUR -> (left / HOUR).let { SensorTimeLeft(if (it == 1L) "1 hr left" else "$it hrs left", urgent = true) }
                else -> SensorTimeLeft("${(left / MIN).coerceAtLeast(1)} min left", urgent = true)
            }
        }
    }
}
