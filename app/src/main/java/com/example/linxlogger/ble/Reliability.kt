package com.example.linxlogger.ble

import kotlin.math.min
import kotlin.random.Random

/**
 * Delay before the n-th fresh reconnect attempt: base × 2ⁿ, capped, with ±jitter
 * so we don't retry in lock-step with the Linx app.
 *
 * Android's autoConnect stays pending between attempts, so a sensor that comes
 * back in range reconnects immediately — these attempts only recover from a
 * stuck/dead pending connection (e.g. after GATT error 133).
 */
class ReconnectBackoff(
    private val baseMs: Long = 15_000L,
    private val maxMs: Long = 300_000L,
    private val jitter: Double = 0.2,
    private val random: Random = Random.Default,
) {
    var attempt = 0
        private set

    /** Delay for the current attempt, then advance to the next one. */
    fun nextDelayMs(): Long {
        val exp = baseMs * (1L shl min(attempt, 20))
        val capped = min(exp, maxMs)
        attempt++
        val factor = 1.0 + (random.nextDouble() * 2 - 1) * jitter
        return (capped * factor).toLong()
    }

    fun reset() {
        attempt = 0
    }
}

/** Why the link to the sensor is gone. */
enum class LossKind {
    /** Out of range, interference, phone BLE hiccup — keep trying. */
    TEMPORARY,
    /** Session start + run time has passed (15-day sensor is done). */
    SESSION_EXPIRED,
    /** Sensor reported "session stopped" (removed, failed, stopped early). */
    SESSION_STOPPED,
}

object LinkDiagnosis {

    /** Bit 0 of the Sensor Status Annunciation status octet. */
    private const val STATUS_SESSION_STOPPED = 0x01

    fun classify(nowMillis: Long, sessionEndMillis: Long?, lastStatus: SensorStatus): LossKind = when {
        lastStatus.status and STATUS_SESSION_STOPPED != 0 -> LossKind.SESSION_STOPPED
        sessionEndMillis != null && nowMillis >= sessionEndMillis -> LossKind.SESSION_EXPIRED
        else -> LossKind.TEMPORARY
    }

    fun isSessionOver(nowMillis: Long, sessionEndMillis: Long?, lastStatus: SensorStatus) =
        classify(nowMillis, sessionEndMillis, lastStatus) != LossKind.TEMPORARY
}
