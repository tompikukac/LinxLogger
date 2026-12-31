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
            Text("Period", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SegmentedChoice(Summary.PERIOD_DAYS, periodDays, { "$it d" }, onPeriod)
        }
        if (state == null || state.days != periodDays) {
            Text("Working it out…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        FindingsCard(state)
        if (state.data.current.readings > 0) NumbersCard(state)
        ClaudeCard(state.shareText)
        Text(
            "Worked out by the app from your readings and notes — a look back, not medical advice.",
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
    val fmt = SimpleDateFormat("d MMM", Locale.getDefault())
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Last ${state.days} days · ${fmt.format(state.data.fromMs)} – ${fmt.format(state.data.toMs)}",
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
    fun pct(share: Double) = if (share > 0 && share < 0.1) String.format(Locale.US, "%.1f %%", share * 100)
        else "${Math.round(share * 100)} %"
    val rows: List<Triple<String, (PeriodNumbers) -> String?, String?>> = listOf(
        Triple("Average", { n -> n.meanMmol?.mmolText() }, null),
        Triple("GMI", { n -> n.gmiPercent?.let { String.format(Locale.US, "%.1f %%", it) } }, null),
        Triple("CV", { n -> n.cv?.let { "${Math.round(it * 100)} %" } }, "≤ 36 %"),
        Triple("In range 3.9–10.0", { n -> if (n.readings > 0) pct(n.inRange) else null }, "> 70 %"),
        Triple("Below 3.9", { n -> if (n.readings > 0) pct(n.below) else null }, "< 4 %"),
        Triple("Below 3.0", { n -> if (n.readings > 0) pct(n.veryLow) else null }, "< 1 %"),
        Triple("Above 10.0", { n -> if (n.readings > 0) pct(n.above) else null }, "< 25 %"),
        Triple("Above 13.9", { n -> if (n.readings > 0) pct(n.veryHigh) else null }, "< 5 %"),
        Triple("Readings there", { n -> pct(n.coverage) }, null),
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row {
                Text("", Modifier.weight(1.6f))
                Header("Last ${state.days} d", Modifier.weight(1f))
                Header("${state.days} d before", Modifier.weight(1f))
                Header("Goal", Modifier.weight(0.8f))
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
                "The phone keeps every reading for 90 days, so the 90 days before can't be compared yet.",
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
            Text("Deeper analysis", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "Opens the Claude app with these numbers and your notes (with their text) as a message, ready to send — " +
                    "you can ask follow-up questions there. Nothing leaves the phone until you send it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { SummaryShareIntent.toClaude(context, text) }) { Text("Analyse with Claude") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { SummaryShareIntent.chooser(context, text) }) { Text("Other app…") }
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
        putExtra(Intent.EXTRA_SUBJECT, "Glucose summary")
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
        context.startActivity(Intent.createChooser(send(text), "Analyse with…"))
    }
}
