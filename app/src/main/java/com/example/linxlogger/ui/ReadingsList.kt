package com.example.linxlogger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.GlucoseReading
import java.text.SimpleDateFormat
import java.util.*

// Readings list on the Glucose tab: short list + full list with gap rows (split from GlucoseScreen.kt, M15 item 17).

private sealed interface HistoryRow {
    val key: String
    data class Reading(val r: GlucoseReading) : HistoryRow {
        override val key get() = "r${r.record.timeOffsetMin}"
    }
    data class Gap(val missingMin: Int, val afterOffset: Int) : HistoryRow {
        override val key get() = "g$afterOffset"
    }
}

/** Newest first, with a marker row wherever minutes are missing. */
private fun historyRows(readings: List<GlucoseReading>): List<HistoryRow> {
    val gaps = CgmParser.findGaps(readings.map { it.record.timeOffsetMin }).associateBy { it.afterOffset }
    return buildList {
        for (r in readings.asReversed()) {
            // A gap "after" offset X sits just above X in a newest-first list
            gaps[r.record.timeOffsetMin]?.let { add(HistoryRow.Gap(it.missingMin, it.afterOffset)) }
            add(HistoryRow.Reading(r))
        }
    }
}

@Composable
private fun HistoryRowText(row: HistoryRow, fmt: SimpleDateFormat) {
    when (row) {
        is HistoryRow.Reading -> {
            val r = row.r
            val flag = if (r.record.annunciation.isEmpty) "" else "  ⚠"
            Text(
                "${fmt.format(Date(r.epochMillis))}   ${r.mmol.mmolText().padStart(4)} mmol/L$flag",
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp
            )
        }
        is HistoryRow.Gap -> Text(
            "   ┄ ${row.missingMin} min missing ┄",
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.error
        )
    }
}

/** The last [SHORT_LIST] readings inside the readings card (no lazy list), then "Show all". */
@Composable
internal fun ShortHistory(readings: List<GlucoseReading>, onShowAll: () -> Unit) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val rows = remember(readings) {
        val all = historyRows(readings)
        var n = 0
        all.takeWhile { if (it is HistoryRow.Reading) ++n <= SHORT_LIST else n < SHORT_LIST }
    }
    Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        rows.forEach { HistoryRowText(it, fmt) }
        if (readings.size > SHORT_LIST) {
            TextButton(onClick = onShowAll, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Show all ${readings.size} readings ›")
            }
        }
    }
}

/** Full list (own screen behind "Show all"), lazy so 1 440 rows scroll smoothly. */
@Composable
fun HistoryList(readings: List<GlucoseReading>, modifier: Modifier = Modifier) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val rows = remember(readings) { historyRows(readings) }
    val listState = rememberLazyListState()

    // Lazy lists keep the first visible item anchored, so items inserted above it
    // (newer readings) would stay off-screen. Jump to the newest when it changes.
    val newestKey = readings.lastOrNull()?.record?.timeOffsetMin
    LaunchedEffect(newestKey) {
        if (newestKey != null) listState.scrollToItem(0)
    }

    Card(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(rows, key = { it.key }) { row -> HistoryRowText(row, fmt) }
        }
    }
}

/** Readings shown in the list on the Glucose tab; the rest is behind "Show all". */
private const val SHORT_LIST = 60
