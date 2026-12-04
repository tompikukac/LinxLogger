package com.example.linxlogger.ui

import kotlin.math.roundToLong

/** Glucose bands used to colour the measurement card (mmol/L). Pure, unit-tested. */
enum class GlucoseRange {
    VERY_LOW,   // < 3.0
    LOW,        // 3.0 – < 3.9
    IN_RANGE,   // 3.9 – 10.0
    HIGH,       // > 10.0 – 13.0
    VERY_HIGH;  // > 13.0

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
                shown <= 10.0 -> IN_RANGE
                shown <= 13.0 -> HIGH
                else -> VERY_HIGH
            }
        }
    }
}
