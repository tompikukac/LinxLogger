package com.example.linxlogger.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.linxlogger.notes.NoteRow
import com.example.linxlogger.notes.NoteCategory
import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.ui.theme.Mauve
import com.example.linxlogger.ui.theme.OnMauve
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Notes tab (sketches 5–8, 2026-12-17): every note, newest first, by day — time, the glucose value at that time
 * in its range colour, the text (line breaks kept), "waiting to upload" until the server has it. A row opens the
 * note for editing; "New note" ([NewNoteButton], in the screen's Scaffold so the Undo bar lifts it) opens one at
 * the current time.
 */
@Composable
fun NotesScreen(notes: List<NoteRow>, onOpen: (NoteRow) -> Unit, modifier: Modifier = Modifier) {
    val now = System.currentTimeMillis()
    val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    val fullDay = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
    Box(modifier) {
        if (notes.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No notes yet", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Add one with \"New note\", or tap a point on the glucose chart and then +.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                notes.groupBy { noteDayLabel(it.note.epochMillis, now) }.forEach { (day, rows) ->
                    item(key = "day-$day") {
                        val t = rows.first().note.epochMillis
                        val label = if (day == "Today" || day == "Yesterday") "$day · ${fullDay.format(Date(t))}" else day
                        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 2.dp, top = 8.dp))
                    }
                    items(rows, key = { it.note.id }) { row -> NoteRowCard(row, timeFmt.format(Date(row.note.epochMillis))) { onOpen(row) } }
                }
            }
        }
    }
}

/** The Notes tab's "New note" button (a new note at the current time). */
@Composable
fun NewNoteButton(onNew: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onNew,
        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
        text = { Text("New note") },
        containerColor = Mauve,
        contentColor = OnMauve,
    )
}

@Composable
private fun NoteRowCard(row: NoteRow, time: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(time, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                row.mmol?.let { Text(it.mmolText(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = lineColor(GlucoseRange.of(it))) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NoteCategory.of(row.note.category)?.let { c ->
                    // category line: icon + name (+ the meter value of a BG check)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(NoteIcons.of(c), contentDescription = null, tint = Mauve, modifier = Modifier.size(15.dp))
                        Text(c.label + (row.note.bgMgdl?.let { " · ${(it / MGDL_PER_MMOL).mmolText()} mmol/L" } ?: ""),
                            style = MaterialTheme.typography.labelMedium, color = Mauve)
                    }
                }
                if (row.note.text.isNotBlank())
                    Text(row.note.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                if (row.waitingForUpload) Text("waiting to upload", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
