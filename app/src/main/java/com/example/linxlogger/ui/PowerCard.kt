package com.example.linxlogger.ui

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
import com.example.linxlogger.power.PowerAction
import com.example.linxlogger.power.PowerAdvice
import com.example.linxlogger.power.PowerSettings
import com.example.linxlogger.power.PowerStatus
import com.example.linxlogger.power.PowerStep

/**
 * Background-running status. Prominent (error colours) while Android can still
 * throttle the app; collapses to one line with optional phone-specific tips once OK.
 */
/** Current background-running status, re-read on every resume (e.g. back from Settings). */
@Composable
fun rememberPowerStatus(): PowerStatus {
    val context = LocalContext.current
    var status by remember { mutableStateOf(PowerSettings.status(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) status = PowerSettings.status(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return status
}

@Composable
fun PowerCard(status: PowerStatus) {
    val steps = remember(status) { PowerAdvice.steps(status) }
    var expanded by remember { mutableStateOf(false) }

    if (status.androidOk) {
        // Fine at the Android level; vendor tips on demand. In a card like the other Settings sections.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Allowed ✓ — readings continue with the screen off",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(vertical = 12.dp)
                    )
                    if (steps.isNotEmpty()) {
                        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(if (expanded) "Hide tips" else "Phone tips", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (expanded) Box(Modifier.padding(end = 8.dp, bottom = 12.dp)) { StepList(steps, status) }
            }
        }
        return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Readings may stop when the screen is off",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            StepList(steps, status)
        }
    }
}

@Composable
private fun StepList(steps: List<PowerStep>, status: PowerStatus) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (step in steps) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("• ${step.text}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                step.action?.let { action ->
                    val label = when (action) {
                        PowerAction.REQUEST_IGNORE_OPTIMIZATIONS -> "Allow"
                        PowerAction.APP_DETAILS -> "App info"
                        PowerAction.VENDOR_AUTOSTART -> "Open"
                    }
                    OutlinedButton(onClick = { PowerSettings.open(context, action) }) { Text(label) }
                }
            }
        }
    }
}
