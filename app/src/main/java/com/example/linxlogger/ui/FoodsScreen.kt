package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.linxlogger.notes.FoodParser
import com.example.linxlogger.stats.AmountStat
import com.example.linxlogger.stats.FoodList
import com.example.linxlogger.stats.FoodStats
import com.example.linxlogger.stats.MealMetrics
import com.example.linxlogger.stats.SummaryInsights
import com.example.linxlogger.stats.SummaryText

/**
 * M22 Stats › Ételek (2026-12-31, Hungarian like the Summary): how much each noted food raised the glucose, from
 * `meals.db` (kept beyond 90 days). One card per food (name + unit) with its amounts side by side, then repeated
 * combinations; medians of meals with a usable 5 h window.
 */
@Composable
fun FoodsScreen(list: FoodList?, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (list == null) {
            Text("Betöltés…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Text(
            "Emelkedés = csúcs 3 órán belül − érték az étkezéskor. Csak az számít egy ételhez, ahol a jegyzet első sora " +
                "egyetlen étel mennyiséggel (pl. „2 bejgli”), és 3 órán belül nem volt újabb étkezés. Medián, legalább " +
                "${FoodStats.MIN_MEALS} alkalomból.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (list.foods.isEmpty() && list.combos.isEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    "Még nincs olyan étel, amit legalább ${FoodStats.MIN_MEALS}-szer rögzítettél mennyiséggel. " +
                        "Az étkezés 5 óra múlva kerül ide.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
        for (f in list.foods) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("${f.name} (${f.unit})", style = MaterialTheme.typography.titleSmall)
                    f.perUnit?.let {
                        Text(
                            "Egységenként kb. ${SummaryInsights.signed(it)} mmol/L",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    AmountHeader()
                    for (a in f.amounts) AmountRow("${FoodParser.amountText(a.amount)} ${f.unit}", a)
                }
            }
        }
        if (list.combos.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Ismétlődő összeállítások", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    AmountHeader()
                    for (c in list.combos) AmountRow(c.label, c.stat)
                }
            }
        }
        val counts = buildList {
            add("${list.usable} kiértékelhető étkezés")
            if (list.uncountable > 0) add("${list.uncountable} vegyes vagy mennyiség nélküli")
            for ((s, n) in list.excluded) add("$n ${excludedLabel(s)}")
        }
        Text(counts.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (list.once.isNotEmpty()) Text(
            "Egyszer rögzítve (még egy kell): ${list.once.joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun excludedLabel(s: MealMetrics.Status) = when (s) {
    MealMetrics.Status.ANOTHER_MEAL -> "kihagyva: 3 órán belül újabb étkezés"
    MealMetrics.Status.SECOND_RISE -> "kihagyva: második emelkedés (nem rögzített evés?)"
    MealMetrics.Status.NO_START -> "kihagyva: nincs mérés az étkezéskor"
    MealMetrics.Status.FEW_READINGS -> "kihagyva: kevés mérés"
    MealMetrics.Status.NO_DATA -> "kihagyva: nincs adat"
    MealMetrics.Status.OK -> ""
}

@Composable
private fun AmountHeader() {
    Row {
        Text("", Modifier.weight(1.6f))
        for ((t, w) in listOf("emelk." to 0.9f, "csúcs" to 0.9f, "felette" to 0.9f, "terhelés" to 0.9f)) {
            Text(t, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End, modifier = Modifier.weight(w))
        }
    }
    Spacer(Modifier.height(4.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun AmountRow(label: String, a: AmountStat) {
    Column(Modifier.padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.6f))
            val cells = listOf(
                SummaryInsights.signed(a.rise),
                "${a.peakAfterMin}′",
                SummaryText.duration(a.aboveStartMin.toLong()).replace(" óra ", "ó ").replace(" óra", " ó").replace(" perc", "′"),
                SummaryInsights.n(a.load),
            )
            cells.forEachIndexed { i, t ->
                Text(t, style = MaterialTheme.typography.bodyMedium, fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.End, modifier = Modifier.weight(0.9f))
            }
        }
        Text(
            "${a.shape.label} · ${a.n} alkalom · kiindulás ${SummaryInsights.n(a.start)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
