package com.example.linxlogger

import com.example.linxlogger.stats.FoodStats
import com.example.linxlogger.stats.MealMetrics
import com.example.linxlogger.stats.MealMetrics.Status
import com.example.linxlogger.stats.MealRow
import com.example.linxlogger.stats.Shape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** M22 Stats › Ételek: food values from stored meal responses. */
class FoodStatsTest {
    private val h = 3_600_000L
    private var t = 1_798_588_800_000L

    private fun row(text: String, rise: Double, status: Status = Status.OK, peakAfter: Int = 50, above: Int = 100, gapH: Long = 24): MealRow {
        t += gapH * h
        return MealRow(t, t, text, MealMetrics(status, 6.0, 6.0 + rise, peakAfter, above, 0, rise * 1.5, emptyList()))
    }

    @Test fun groupsByFoodAndAmount() {
        val list = FoodStats.build(listOf(
            row("2 bejgli", 4.0), row("2 bejgli", 4.4), row("3 bejgli", 5.5),
            row("1 alma", 1.0), row("1 alma", 1.2),
            row("fél pizza kólával", 6.0),          // mixed, a part without amount ⇒ uncountable
            row("pizza", 5.0),                       // no amount
            row("1 kifli", 2.0),                      // only once
            row("2 bejgli", 9.0, Status.SECOND_RISE),
        ))
        assertEquals(listOf("bejgli", "alma"), list.foods.map { it.name })
        val bejgli = list.foods[0]
        assertEquals(listOf(2.0, 3.0), bejgli.amounts.map { it.amount })
        assertEquals(4.2, bejgli.amounts[0].rise, 1e-9)
        assertEquals(2, bejgli.amounts[0].n)
        // rise over amount through (2, 4.0), (2, 4.4), (3, 5.5): slope 1.3 per piece.
        assertEquals(1.3, bejgli.perUnit!!, 1e-9)
        assertNull(list.foods[1].perUnit)
        assertEquals(listOf("1 db kifli"), list.once)
        assertEquals(2, list.uncountable)
        assertEquals(mapOf(Status.SECOND_RISE to 1), list.excluded)
    }

    @Test fun anotherMealWithinThreeHoursIsLeftOut() {
        val list = FoodStats.build(listOf(row("2 bejgli", 4.0), row("1 alma", 1.0, gapH = 2), row("2 bejgli", 4.0), row("2 bejgli", 4.0)))
        assertEquals(mapOf(Status.ANOTHER_MEAL to 1), list.excluded)
        assertEquals(2, list.foods.single().n)
    }

    @Test fun repeatedCombinationsAndShapes() {
        val list = FoodStats.build(listOf(row("2 kifli + 1 bögre kakaó", 3.0), row("1 bögre kakaó, 2 kifli", 3.4)))
        assertEquals("2 db kifli + 1 bögre kakaó", list.combos.single().label)
        assertEquals(3.2, list.combos.single().stat.rise, 1e-9)
        assertEquals(Shape.FLAT, Shape.of(0.8, 30, 20))
        assertEquals(Shape.QUICK, Shape.of(3.0, 40, 80))
        assertEquals(Shape.SLOW, Shape.of(3.0, 90, 120))
        assertEquals(Shape.MEDIUM, Shape.of(3.0, 60, 120))
    }
}
