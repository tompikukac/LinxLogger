package com.example.linxlogger

import com.example.linxlogger.stats.MealMetrics.Status
import com.example.linxlogger.stats.MealResponse
import com.example.linxlogger.stats.MealResponse.MINUTE_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** M22: one meal's response, from made-up minute readings. */
class MealResponseTest {
    private val meal = 1_798_588_800_000L

    /** 6.0 before; +0.1/min up to the peak at 60 min (12.0); −0.05/min after; [extra] added on top. */
    private fun curve(extra: (Int) -> Double = { 0.0 }) = (-40..320).map { i ->
        val v = when { i < 0 -> 6.0; i <= 60 -> 6.0 + 0.1 * i; else -> maxOf(6.0, 12.0 - 0.05 * (i - 60)) }
        meal + i * MINUTE_MS to v + extra(i)
    }

    @Test fun aCleanMeal() {
        val m = MealResponse.analyze(meal, curve())
        assertEquals(Status.OK, m.status)
        assertEquals(6.0, m.start!!, 1e-9)
        assertEquals(12.0, m.peak!!, 1e-9)
        assertEquals(60, m.peakAfterMin)
        assertEquals(100, m.backMin)                       // 12 − 0.05 × 40 = 10.0
        // ≥ 7.0 from minute 10 up to 12 − 0.05·(i−60) ≥ 7 ⇒ i ≤ 160: 151 minutes.
        assertEquals(151, m.aboveStartMin)
        // Area: rise 0.5·60·6 = 180, fall 0.5·120·6 = 360 (minutes × mmol/L) ⇒ 540 / 60 = 9.0 mmol/L·h (± minute steps).
        assertEquals(9.0, m.load!!, 0.15)
        assertEquals(MealResponse.CURVE_POINTS, m.curve.size)
        assertEquals(6.0, m.curve.first()!!, 1e-9)         // −30 min
        assertEquals(11.9, m.curve[18]!!, 1e-9)              // +60 min: mean of 58–62 min
    }

    @Test fun aSecondRiseOrAnotherMealIsFlagged() {
        // +3.0 from minute 120 on: a second rise after the peak.
        assertEquals(Status.SECOND_RISE, MealResponse.analyze(meal, curve { if (it >= 120) 3.0 else 0.0 }).status)
        assertEquals(Status.ANOTHER_MEAL, MealResponse.analyze(meal, curve(), listOf(meal + 90 * MINUTE_MS)).status)
        assertEquals(Status.OK, MealResponse.analyze(meal, curve(), listOf(meal + 200 * MINUTE_MS, meal - 60 * MINUTE_MS)).status)
    }

    @Test fun missingStartOrReadings() {
        assertEquals(Status.NO_START, MealResponse.analyze(meal, curve().filter { it.first > meal + 15 * MINUTE_MS }).status)
        val sparse = MealResponse.analyze(meal, curve().filterIndexed { i, _ -> i % 2 == 0 })
        assertEquals(Status.FEW_READINGS, sparse.status)
        assertNull(sparse.peak)
    }

    @Test fun curveRoundTrips() {
        val c = listOf(6.1, null, 7.25)
        assertEquals("6.1,,7.25", MealResponse.curveText(c))
        assertEquals(c, MealResponse.parseCurve("6.1,,7.25"))
    }
}
