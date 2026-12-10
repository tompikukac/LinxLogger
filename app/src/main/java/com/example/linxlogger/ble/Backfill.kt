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
     * Lowest offset we ever ask for. Records start at offset 1, and the sensor answers
     * "records ≥ 0" with **"no records"** even when it holds some (found 2026-12-10 on a new
     * sensor: 104 records stored, `01 03 01 00 00` → `06 00 01 06`, `01 03 01 01 00` → all of them).
     */
    const val MIN_OFFSET = 1

    /**
     * @param lastKnownOffset newest offset we already have (memory or database), or null
     * @param currentOffset   the sensor's current offset (CGM Status), or null if unknown
     */
    fun from(lastKnownOffset: Int?, currentOffset: Int?): Int {
        val floor = currentOffset?.let { (it - MAX_MIN + 1).coerceAtLeast(MIN_OFFSET) } ?: MIN_OFFSET
        if (lastKnownOffset != null) return maxOf(lastKnownOffset + 1, floor)
        return ((currentOffset ?: 0) - INITIAL_MIN + 1).coerceAtLeast(MIN_OFFSET)
    }
}
