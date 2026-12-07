package com.example.linxlogger.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.linxlogger.alarm.AlarmNotifier
import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmText
import com.example.linxlogger.alarm.AlarmType
import java.util.Locale

/** What the alarms are allowed to do, re-read on every resume (e.g. back from Android's settings). */
data class AlarmPermissions(val notifications: Boolean, val fullScreen: Boolean)

@Composable
fun rememberAlarmPermissions(check: (Context) -> AlarmPermissions): AlarmPermissions {
    val context = LocalContext.current
    var perms by remember { mutableStateOf(check(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) perms = check(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return perms
}

/** Settings → Alarms: on/off, threshold and snooze per alarm, test, sound settings. */
@Composable
fun AlarmCard(
    settings: AlarmSettings?,
    permissions: AlarmPermissions,
    onChange: (AlarmType, AlarmRule) -> Unit,
    onTest: () -> Unit,
) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "A backup only — the Linx app's own alarms stay the primary ones.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!permissions.notifications) {
                Warning("Notifications are off — alarms can't sound.") {
                    context.startActivity(AlarmNotifier.soundSettingsIntent(context))
                }
            }
            if (settings == null) return@Column
            if (settings[AlarmType.URGENT_LOW].enabled && !permissions.fullScreen) {
                Warning("Allow full-screen alarms so an urgent low also shows over the lock screen.") {
                    context.startActivity(AlarmNotifier.fullScreenSettingsIntent(context))
                }
            }
            for (type in AlarmType.entries) {
                HorizontalDivider()
                AlarmRow(type, settings[type]) { onChange(type, it) }
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onTest) { Text("Test alarm") }
                OutlinedButton(onClick = { context.startActivity(AlarmNotifier.soundSettingsIntent(context)) }) {
                    Text("Sound settings")
                }
            }
        }
    }
}

@Composable
private fun Warning(text: String, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        TextButton(onClick = onFix) { Text("Fix") }
    }
}

@Composable
private fun AlarmRow(type: AlarmType, rule: AlarmRule, onChange: (AlarmRule) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(type.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    AlarmText.describe(type),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = rule.enabled, onCheckedChange = { onChange(rule.copy(enabled = it)) })
        }
        if (!rule.enabled) return@Column
        if (type.hasThreshold) {
            val signal = type == AlarmType.SIGNAL_LOSS
            Stepper(
                label = when {
                    signal -> "After"
                    type == AlarmType.HIGH -> "Above"
                    else -> "Below"
                },
                value = if (signal) "${rule.threshold.toInt()} min" else String.format(Locale.US, "%.1f mmol/L", rule.threshold),
                canDown = rule.threshold > type.minThreshold + 1e-9,
                canUp = rule.threshold < type.maxThreshold - 1e-9,
                onDown = { onChange(rule.copy(threshold = rule.threshold - type.thresholdStep)) },
                onUp = { onChange(rule.copy(threshold = rule.threshold + type.thresholdStep)) },
            )
        }
        Stepper(
            label = "Snooze",
            value = "${rule.snoozeMin} min",
            canDown = rule.snoozeMin > AlarmType.SNOOZE_STEP_MIN,
            canUp = rule.snoozeMin < type.maxSnoozeMin,
            onDown = { onChange(rule.copy(snoozeMin = rule.snoozeMin - AlarmType.SNOOZE_STEP_MIN)) },
            onUp = { onChange(rule.copy(snoozeMin = rule.snoozeMin + AlarmType.SNOOZE_STEP_MIN)) },
        )
    }
}

@Composable
internal fun Stepper(label: String, value: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        FilledTonalButton(onClick = onDown, enabled = canDown, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) {
            Text("−")
        }
        Text(value, Modifier.widthIn(min = 104.dp).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyLarge,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        FilledTonalButton(onClick = onUp, enabled = canUp, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) {
            Text("+")
        }
    }
}
