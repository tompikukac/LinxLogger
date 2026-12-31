package com.example.linxlogger.stats

import com.example.linxlogger.notes.FoodParser
import com.example.linxlogger.notes.ParsedMeal

/** One evaluated meal: the note, what it says was eaten, and the response. */
data class MealRow(val noteId: Long, val epochMillis: Long, val text: String, val metrics: MealMetrics) {
    val parsed: ParsedMeal by lazy { FoodParser.parse(text) }
}

/** Medians over the meals of one food amount (or one combination). */
data class AmountStat(
    val amount: Double,
    val n: Int,
    val rise: Double,
    val peakAfterMin: Int,
    val aboveStartMin: Int,
    val load: Double,
    val start: Double,
) {
    val shape: Shape get() = Shape.of(rise, peakAfterMin, aboveStartMin)
}

enum class Shape(val label: String) {
    FLAT("alig emel"), QUICK("gyors, rövid"), MEDIUM("közepes"), SLOW("lassú, elnyújtott");

    companion object {
        fun of(rise: Double, peakAfterMin: Int, aboveStartMin: Int) = when {
            rise < 1.0 -> FLAT
            peakAfterMin <= 45 && aboveStartMin <= 90 -> QUICK
            peakAfterMin >= 75 || aboveStartMin >= 150 -> SLOW
            else -> MEDIUM
        }
    }
}

/** A food (name + unit) with its amounts side by side; [perUnit] = rise per unit when ≥ 2 amounts were eaten. */
data class FoodStat(val name: String, val unit: String, val amounts: List<AmountStat>, val perUnit: Double?) {
    val n: Int get() = amounts.sumOf { it.n }
    val maxLoad: Double get() = amounts.maxOf { it.load }
    fun label(a: AmountStat) = "${FoodParser.amountText(a.amount)} $unit $name"
}

/** A repeated identical combination ("2 db kifli + 1 bögre kakaó"). */
data class ComboStat(val label: String, val stat: AmountStat)

data class FoodList(
    /** Foods with at least [FoodStats.MIN_MEALS] usable meals, highest load first. */
    val foods: List<FoodStat>,
    val combos: List<ComboStat>,
    /** Foods seen once so far ("2 db bejgli"), for a "needs more" line. */
    val once: List<String>,
    val usable: Int,
    /** Meals left out: not countable (mixed, no amount, no food recognised). */
    val uncountable: Int,
    /** Meals left out by their data: [MealMetrics.Status] ≠ OK, or another noted meal within 3 h after. */
    val excluded: Map<MealMetrics.Status, Int>,
)

/**
 * M22 Stats › Ételek (2026-12-31): food values from the stored meal responses — pure, unit-tested. A meal counts for a
 * food only if it was that one food with an amount ([ParsedMeal.single]) and its response is usable; identical countable
 * combinations get their own rows. Medians, because single meals vary (start value, time of day, exercise).
 */
object FoodStats {
    const val MIN_MEALS = 2

    fun build(rows: List<MealRow>): FoodList {
        val mealTimes = rows.map { it.epochMillis }
        val excluded = mutableMapOf<MealMetrics.Status, Int>()
        val usable = rows.filter { r ->
            val another = mealTimes.any { it > r.epochMillis && it <= r.epochMillis + MealResponse.PEAK_MIN * MealResponse.MINUTE_MS }
            val status = if (r.metrics.status == MealMetrics.Status.OK && another) MealMetrics.Status.ANOTHER_MEAL else r.metrics.status
            if (status != MealMetrics.Status.OK) excluded.merge(status, 1, Int::plus)
            status == MealMetrics.Status.OK
        }
        val singles = usable.filter { it.parsed.single != null }
        val combos = usable.filter { it.parsed.single == null && it.parsed.comboKey != null }
        val uncountable = usable.size - singles.size - combos.size

        val byFood = singles.groupBy { it.parsed.single!!.key }
        val foods = byFood.values.filter { it.size >= MIN_MEALS }.map { meals ->
            val item = meals.first().parsed.single!!
            val amounts = meals.groupBy { it.parsed.single!!.amount!! }.map { (amount, ms) -> stat(amount, ms) }.sortedBy { it.amount }
            FoodStat(item.name, item.unit, amounts, perUnit(meals))
        }.sortedByDescending { it.maxLoad }
        val once = byFood.values.filter { it.size < MIN_MEALS }.map { m ->
            val i = m.first().parsed.single!!
            "${FoodParser.amountText(i.amount!!)} ${i.unit} ${i.name}"
        }.sorted()
        val comboStats = combos.groupBy { it.parsed.comboKey!! }.values.filter { it.size >= MIN_MEALS }
            .map { ms -> ComboStat(FoodParser.describe(ms.first().parsed), stat(1.0, ms)) }
            .sortedByDescending { it.stat.load }
        return FoodList(foods, comboStats, once, usable.size, uncountable, excluded)
    }

    private fun median(v: List<Double>): Double = v.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }

    private fun stat(amount: Double, ms: List<MealRow>): AmountStat {
        val m = ms.map { it.metrics }
        return AmountStat(
            amount, ms.size,
            median(m.map { it.rise!! }),
            median(m.map { it.peakAfterMin!!.toDouble() }).toInt(),
            median(m.map { it.aboveStartMin!!.toDouble() }).toInt(),
            median(m.map { it.load!! }),
            median(m.map { it.start!! }),
        )
    }

    /** Least-squares slope of rise over amount, through the meals; null unless ≥ 2 different amounts and ≥ 3 meals. */
    fun perUnit(meals: List<MealRow>): Double? {
        val xy = meals.map { it.parsed.single!!.amount!! to it.metrics.rise!! }
        if (xy.size < 3 || xy.map { it.first }.distinct().size < 2) return null
        val mx = xy.map { it.first }.average(); val my = xy.map { it.second }.average()
        val sxx = xy.sumOf { (x, _) -> (x - mx) * (x - mx) }
        return xy.sumOf { (x, y) -> (x - mx) * (y - my) } / sxx
    }
}
