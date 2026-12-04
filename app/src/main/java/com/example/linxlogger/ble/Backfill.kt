package com.example.linxlogger.ble

/**
 * Where an RACP request should start (time offset, minutes since session start).
 * Pure, unit-tested.
 */
object Backfill {

    /** First connect with no stored history: fetch this many minutes. */
    const val INITIAL_MIN = 180

    /** Never request more than this in one go (24 h ≈ 90 notifications, a few seconds). */
    const val MAX_MIN = 1440

    /**
     * @param lastKnownOffset newest offset we already have (memory or database), or null
     * @param currentOffset   the sensor's current offset (CGM Status), or null if unknown
     */
    fun from(lastKnownOffset: Int?, currentOffset: Int?): Int {
        val floor = currentOffset?.let { (it - MAX_MIN + 1).coerceAtLeast(0) } ?: 0
        if (lastKnownOffset != null) return maxOf(lastKnownOffset + 1, floor)
        return ((currentOffset ?: 0) - INITIAL_MIN + 1).coerceAtLeast(0)
    }
}
