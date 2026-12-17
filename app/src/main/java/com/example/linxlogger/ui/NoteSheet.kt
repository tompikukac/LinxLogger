package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.linxlogger.notes.NotesRepository
import com.example.linxlogger.ui.theme.Coral
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What the note window edits: a new note ([id] null) at [epochMillis], or an existing one. */
data class NoteDraft(val id: Long?, val epochMillis: Long, val text: String = "")

/**
 * The note window (sketches 2, 6, 7 — 2026-12-17): the time (tap ⇒ date, then time), the glucose value at that
 * time, the text with the keyboard open, Cancel / Save, and Delete for an existing note. Opened from the chart's
 * "+" (time of the tapped reading), from a note marker (Edit), and from the Notes tab (new = now, or a row).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteSheet(
    draft: NoteDraft,
    glucoseAt: suspend (Long) -> Double?,
    onSave: (Long?, Long, String) -> Unit,
    onDelete: ((Long) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var time by rememberSaveable { mutableLongStateOf(draft.epochMillis) }
    var text by rememberSaveable { mutableStateOf(draft.text) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    val mmol by produceState<Double?>(null, time) { value = glucoseAt(time) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp).navigationBarsPadding().imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(if (draft.id == null) "New note" else "Edit note", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDate = true }, shape = RoundedCornerShape(8.dp)) {
                    Text(noteTimeLabel(time, System.currentTimeMillis()))
                }
                mmol?.let { v ->
                    val range = GlucoseRange.of(v)
                    Surface(color = rangeColor(range), contentColor = onRangeColor(range), shape = RoundedCornerShape(8.dp)) {
                        Text("${v.mmolText()} mmol/L", Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                } ?: Text("no reading at that time", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(NotesRepository.MAX_LENGTH) },
                label = { Text("Note") },
                placeholder = { Text("What happened?") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).focusRequester(focus),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (draft.id != null && onDelete != null) {
                    TextButton(onClick = { onDelete(draft.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = Coral, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Delete", color = Coral)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onSave(draft.id, time, text) }, enabled = text.isNotBlank()) { Text("Save") }
            }
        }
    }

    if (pickDate) {
        // The date picker works in UTC days: hand it the local day, read it back as the local day.
        val local = Calendar.getInstance().apply { timeInMillis = time }
        val utcDay = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear(); set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
        val state = rememberDatePickerState(initialSelectedDateMillis = utcDay)
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { d ->
                        val picked = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = d }
                        time = Calendar.getInstance().apply {
                            timeInMillis = time
                            set(picked.get(Calendar.YEAR), picked.get(Calendar.MONTH), picked.get(Calendar.DAY_OF_MONTH))
                        }.timeInMillis
                    }
                    pickDate = false; pickTime = true
                }) { Text("Next") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }
    if (pickTime) {
        val c = Calendar.getInstance().apply { timeInMillis = time }
        val state = rememberTimePickerState(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = {
                    time = Calendar.getInstance().apply {
                        timeInMillis = time
                        set(Calendar.HOUR_OF_DAY, state.hour); set(Calendar.MINUTE, state.minute)
                        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    pickTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancel") } },
            text = { TimePicker(state = state) },
        )
    }
}

/** "Today · 21:20", "Yesterday · 19:10", "Tue, Dec 15 · 18:30" (the year only when it isn't this year). */
fun noteTimeLabel(t: Long, now: Long): String = noteDayLabel(t, now) + " · " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

fun noteDayLabel(t: Long, now: Long): String {
    fun day(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    val yesterday = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    val sameYear = Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.YEAR) ==
        Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
    return when (day(t)) {
        day(now) -> "Today"
        day(yesterday) -> "Yesterday"
        else -> SimpleDateFormat(if (sameYear) "EEE, MMM d" else "EEE, MMM d, yyyy", Locale.getDefault()).format(Date(t))
    }
}
