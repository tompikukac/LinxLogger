package com.example.linxlogger.ui

import kotlin.math.roundToLong

/**
 * Glucose bands used to colour the measurement card, top bar, notification and chart (mmol/L).
 * Pure, unit-tested. Six bands since 2026-12-05: the old 3.9–10.0 "in range" is split at 7.8
 * ("time in tight range", typical for people without diabetes).
 */
enum class GlucoseRange {
    VERY_LOW,   // < 3.0           blue
    LOW,        // 3.0 – < 3.9     turquoise
    IN_RANGE,   // 3.9 – 7.8       green (tight range)
    UPPER,      // > 7.8 – 10.0    yellow
    HIGH,       // > 10.0 – 13.0   red
    VERY_HIGH;  // > 13.0          alarming red

    companion object {
        /**
         * Classifies the value as displayed (rounded to one decimal), so the colour always
         * agrees with the number on screen: 3.86 shows "3.9" and counts as in range.
         */
        fun of(mmol: Double): GlucoseRange {
            val shown = (mmol * 10).roundToLong() / 10.0
            return when {
                shown < 3.0 -> VERY_LOW
                shown < 3.9 -> LOW
                shown <= 7.8 -> IN_RANGE
                shown <= 10.0 -> UPPER
                shown <= 13.0 -> HIGH
                else -> VERY_HIGH
            }
        }
    }
}
