package com.example.linxlogger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmType
import java.util.Locale

/**
 * M20b-1 — Settings › Watch alerts: per alarm "also on the watch" — the phone sends it to the LinxLogger watch app,
 * which shows it and vibrates (Galaxy Wearable never forwards our notifications). Thresholds and snooze are the phone's,
 * shown read-only; a switch is greyed out while that alarm is off on the phone. Everything off by default.
 */
@Composable
fun WatchAlertsCard(
    settings: AlarmSettings?,
    watchConnected: Boolean,
    onChange: (AlarmType, AlarmRule) -> Unit,
    onTest: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Choose which of the phone's alarms also show on your watch. Same thresholds and snooze as on " +
                    "the phone — change them under Alarms. The watch vibrates (urgent low longer) and repeats with " +
                    "the phone; Snooze on the watch snoozes the phone too. If the watch is out of reach when an " +
                    "alarm goes off, only the phone alarms.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                if (watchConnected) "Watch connected ✓" else "No watch with LinxLogger connected right now",
                style = MaterialTheme.typography.bodySmall,
                color = if (watchConnected) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            if (settings == null) return@Column
            for (type in AlarmType.entries) {
                HorizontalDivider()
                WatchRow(type, settings[type]) { onChange(type, settings[type].copy(toWatch = it)) }
            }
            HorizontalDivider()
            OutlinedButton(onClick = onTest) { Text("Send test alert to watch") }
            Text(
                "Nothing on the watch? Open LinxLogger on the watch once (app list) and allow notifications.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WatchRow(type: AlarmType, rule: AlarmRule, onToWatch: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(type.label, style = MaterialTheme.typography.titleMedium)
            Text(
                if (!rule.enabled) "Off on the phone" else phoneRule(type, rule),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = rule.sendsToWatch, enabled = rule.enabled, onCheckedChange = onToWatch)
    }
}

/** "Below 3.0 mmol/L · snooze 15 min". */
private fun phoneRule(type: AlarmType, rule: AlarmRule): String {
    val limit = when {
        type == AlarmType.SIGNAL_LOSS -> "After ${rule.threshold.toInt()} min"
        !type.hasThreshold -> null
        type == AlarmType.HIGH -> String.format(Locale.US, "Above %.1f mmol/L", rule.threshold)
        else -> String.format(Locale.US, "Below %.1f mmol/L", rule.threshold)
    }
    return listOfNotNull(limit, "snooze ${rule.snoozeMin} min").joinToString(" · ")
}
