package com.example.linxlogger

import com.example.linxlogger.ble.LinkDiagnosis
import com.example.linxlogger.ble.LossKind
import com.example.linxlogger.ble.ReconnectBackoff
import com.example.linxlogger.ble.SensorStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReliabilityTest {

    @Test fun backoffDoublesAndCaps() {
        val b = ReconnectBackoff(baseMs = 1_000, maxMs = 10_000, jitter = 0.0)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 10_000L, 10_000L), List(6) { b.nextDelayMs() })
        assertEquals(6, b.attempt)
    }

    @Test fun backoffResets() {
        val b = ReconnectBackoff(baseMs = 1_000, maxMs = 10_000, jitter = 0.0)
        repeat(4) { b.nextDelayMs() }
        b.reset()
        assertEquals(1_000L, b.nextDelayMs())
    }

    @Test fun backoffJitterStaysInRange() {
        val b = ReconnectBackoff(baseMs = 10_000, maxMs = 10_000, jitter = 0.2, random = Random(42))
        repeat(100) {
            val d = b.nextDelayMs()
            assertTrue("delay $d out of range", d in 8_000L..12_000L)
        }
    }

    @Test fun backoffDoesNotOverflowAfterManyAttempts() {
        val b = ReconnectBackoff(baseMs = 15_000, maxMs = 300_000, jitter = 0.0)
        repeat(1_000) { b.nextDelayMs() }
        assertEquals(300_000L, b.nextDelayMs())
    }

    private val ok = SensorStatus.NONE
    private val now = 1_000_000L

    @Test fun temporaryLossWhileSessionRunning() =
        assertEquals(LossKind.TEMPORARY, LinkDiagnosis.classify(now, sessionEndMillis = now + 60_000, lastStatus = ok))

    @Test fun temporaryLossWhenSessionEndUnknown() =
        assertEquals(LossKind.TEMPORARY, LinkDiagnosis.classify(now, sessionEndMillis = null, lastStatus = ok))

    @Test fun expiredAfterSessionEnd() =
        assertEquals(LossKind.SESSION_EXPIRED, LinkDiagnosis.classify(now, sessionEndMillis = now, lastStatus = ok))

    @Test fun stoppedBitWinsEvenBeforeEnd() =
        assertEquals(
            LossKind.SESSION_STOPPED,
            LinkDiagnosis.classify(now, sessionEndMillis = now + 60_000, lastStatus = SensorStatus(0x01, 0, 0))
        )

    @Test fun otherStatusBitsAreNotSessionEnd() =
        assertEquals(
            LossKind.TEMPORARY,
            LinkDiagnosis.classify(now, sessionEndMillis = now + 60_000, lastStatus = SensorStatus(0x02, 0, 0x05))
        )
}
