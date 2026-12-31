package com.example.linxlogger.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.linxlogger.stats.Finding
import com.example.linxlogger.stats.PeriodNumbers
import com.example.linxlogger.stats.Summary
import com.example.linxlogger.stats.SummaryInsights
import com.example.linxlogger.stats.SummaryText
import com.example.linxlogger.ui.theme.CvBorderline
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * M22 Stats › Summary (2026-12-30): a short look back over 7 / 14 / 30 / 90 days (default 14), compared with the same
 * length before — rule-based findings, the main numbers side by side, and "Analyse with Claude", which hands the numbers
 * and the notes as text to the Claude app (or any app). Computed when shown; nothing is sent without the tap.
 */
@Composable
fun SummaryScreen(state: SummaryUiState?, periodDays: Int, modifier: Modifier = Modifier, onPeriod: (Int) -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Időszak", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SegmentedChoice(Summary.PERIOD_DAYS, periodDays, { "$it nap" }, onPeriod)
        }
        if (state == null || state.days != periodDays) {
            Text("Számolás…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        FindingsCard(state)
        if (state.data.current.readings > 0) NumbersCard(state)
        ClaudeCard(state.shareText)
        Text(
            "Az app számolta a mérésekből és a jegyzetekből — visszatekintés, nem orvosi tanács.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun kindColor(k: Finding.Kind): Color = when (k) {
    Finding.Kind.ALERT -> CvHigh
    Finding.Kind.NOTE -> CvBorderline
    Finding.Kind.GOOD -> CvGood
    Finding.Kind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun FindingsCard(state: SummaryUiState) {
    val fmt = SimpleDateFormat("MMM d.", SummaryText.HU)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Összefüggések · elmúlt ${state.days} nap · ${fmt.format(state.data.fromMs)} – ${fmt.format(state.data.toMs)}",
                style = MaterialTheme.typography.labelLarge,
            )
            for (f in state.findings) {
                Row {
                    Box(Modifier.padding(top = 6.dp).size(8.dp).background(kindColor(f.kind), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(f.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun NumbersCard(state: SummaryUiState) {
    val c = state.data.current
    val p = state.data.previous.takeIf { it.readings > 0 }
    fun pct(share: Double) = if (share > 0 && share < 0.1) String.format(Locale.US, "%.1f %%", share * 100).replace('.', ',')
        else "${Math.round(share * 100)} %"
    val rows: List<Triple<String, (PeriodNumbers) -> String?, String?>> = listOf(
        Triple("Átlag", { n -> n.meanMmol?.let { SummaryInsights.n(it) } }, null),
        Triple("GMI", { n -> n.gmiPercent?.let { String.format(Locale.US, "%.1f %%", it).replace('.', ',') } }, null),
        Triple("CV", { n -> n.cv?.let { "${Math.round(it * 100)} %" } }, "≤ 36 %"),
        Triple("3,9–10,0 között", { n -> if (n.readings > 0) pct(n.inRange) else null }, "> 70 %"),
        Triple("3,9 alatt", { n -> if (n.readings > 0) pct(n.below) else null }, "< 4 %"),
        Triple("3,0 alatt", { n -> if (n.readings > 0) pct(n.veryLow) else null }, "< 1 %"),
        Triple("10,0 felett", { n -> if (n.readings > 0) pct(n.above) else null }, "< 25 %"),
        Triple("13,9 felett", { n -> if (n.readings > 0) pct(n.veryHigh) else null }, "< 5 %"),
        Triple("Meglévő mérés", { n -> pct(n.coverage) }, null),
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row {
                Text("", Modifier.weight(1.6f))
                Header("Elmúlt ${state.days} n.", Modifier.weight(1f))
                Header("Előtte", Modifier.weight(1f))
                Header("Cél", Modifier.weight(0.8f))
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            for ((label, value, goal) in rows) {
                Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.6f))
                    Cell(value(c), Modifier.weight(1f), bold = true)
                    Cell(p?.let(value), Modifier.weight(1f))
                    Cell(goal, Modifier.weight(0.8f), muted = true)
                }
            }
            if (state.days == 90) Text(
                "A telefon 90 napig őrzi a méréseket, így az előző 90 nappal még nem vethető össze.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun Header(text: String, modifier: Modifier) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End, modifier = modifier)

@Composable
private fun Cell(text: String?, modifier: Modifier, bold: Boolean = false, muted: Boolean = false) =
    Text(
        text ?: "–",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        color = if (muted || text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.End,
        modifier = modifier,
    )

@Composable
private fun ClaudeCard(text: String) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Mélyebb elemzés", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "Megnyitja a Claude appot ezekkel a számokkal és a jegyzeteiddel (szövegükkel) egy elküldésre kész üzenetben — " +
                    "ott vissza is kérdezhetsz. Amíg nem küldöd el, semmi sem hagyja el a telefont.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { SummaryShareIntent.toClaude(context, text) }) { Text("Elemzés Claude-dal") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { SummaryShareIntent.chooser(context, text) }) { Text("Másik app…") }
            }
        }
    }
}

/** Hands the summary text to the Claude app, or to the app the user picks (2026-12-30). */
object SummaryShareIntent {
    const val CLAUDE_PACKAGE = "com.anthropic.claude"

    private fun send(text: String) = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, "Vércukor-összefoglaló")
    }

    /** Straight to the Claude app; the share sheet when it isn't installed. */
    fun toClaude(context: Context, text: String) {
        try {
            context.startActivity(send(text).setPackage(CLAUDE_PACKAGE))
        } catch (e: ActivityNotFoundException) {
            chooser(context, text)
        }
    }

    fun chooser(context: Context, text: String) {
        context.startActivity(Intent.createChooser(send(text), "Elemzés ezzel…"))
    }
}
