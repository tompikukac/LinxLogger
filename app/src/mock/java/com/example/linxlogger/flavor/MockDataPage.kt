package com.example.linxlogger.flavor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.container
import com.example.linxlogger.mock.MockRuntime
import com.example.linxlogger.mock.Scenario
import com.example.linxlogger.mock.ScenarioEngine
import com.example.linxlogger.mock.Speed
import com.example.linxlogger.ui.MeasurementStyle
import com.example.linxlogger.ui.MenuRow
import com.example.linxlogger.ui.SegmentedChoice
import com.example.linxlogger.ui.SettingsSubPage
import com.example.linxlogger.ui.Stepper
import com.example.linxlogger.ui.mmolText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Settings › Mock data (mock build only, M19). */
@Composable
fun FlavorSettingsRows(onOpen: () -> Unit) {
    val info by MockRuntime.cgm(LocalContext.current).info.collectAsState()
    MenuRow(
        "Mock data",
        "${info.session.scenario.label} · ${Speed.label(info.session.speed)}" + if (info.replaying) " · replaying" else "",
    ) { onOpen() }
}

@Composable
fun FlavorSettingsPage(measurement: MeasurementStyle, onBack: () -> Unit) {
    SettingsSubPage("Mock data", measurement, onBack) { MockDataContent() }
}

@Composable
private fun MockDataContent() {
    val context = LocalContext.current
    val cgm = remember { MockRuntime.cgm(context) }
    val info by cgm.info.collectAsState()
    val scope = rememberCoroutineScope()
    val s = info.session
    val time = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }

    // Status of the simulated sensor.
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Simulated sensor ${s.name}", style = MaterialTheme.typography.titleSmall)
            Text("Scenario: ${s.scenario.label} · seed ${s.seed}", style = MaterialTheme.typography.bodyMedium)
            val newest = s.startMillis + info.cursor * 60_000L
            Text(
                when {
                    info.replaying -> "Replaying the last 24 h at ${Speed.label(s.speed)} — stored up to ${time.format(Date(newest))}"
                    info.cursor < 0 -> "No record yet"
                    else -> "Live — one reading per minute, newest ${time.format(Date(newest))}"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                if (info.linkUp) "Link up (as if the Linx app were connected)" else "Link down — the app waits for it to come back",
                style = MaterialTheme.typography.bodySmall,
                color = if (info.linkUp) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            Text(
                "Session ends ${time.format(Date(s.startMillis + s.runTimeHours * 3_600_000L))}" +
                    (s.stopAt?.let { " · stops ${time.format(Date(s.startMillis + it * 60_000L))}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Start a scenario (= a new simulated sensor).
    var scenario by rememberSaveable { mutableStateOf(s.scenario) }
    var speed by rememberSaveable { mutableIntStateOf(s.speed) }
    var seed by rememberSaveable { mutableIntStateOf(s.seed) }
    var clear by rememberSaveable { mutableStateOf(true) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Start a scenario", style = MaterialTheme.typography.titleSmall)
            for (sc in Scenario.entries) {
                Row(
                    Modifier.fillMaxWidth().selectable(selected = sc == scenario, onClick = { scenario = sc }),
                    verticalAlignment = Alignment.Top,
                ) {
                    RadioButton(selected = sc == scenario, onClick = { scenario = sc })
                    Column(Modifier.padding(top = 12.dp)) {
                        Text(sc.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(sc.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Speed", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                SegmentedChoice(Speed.CHOICES, speed, Speed::label) { speed = it }
            }
            Text(
                if (speed == Speed.LIVE) "Live: the 24 h history is there at once (the app fetches the last 3 h first, like a first connect), then one reading per minute."
                else "Replays the last 24 h at ${Speed.label(speed)} (${24 * 60 / speed} min), then one reading per minute.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Stepper("Seed", "$seed", canDown = seed > 1, canUp = seed < 99, onDown = { seed-- }, onUp = { seed++ })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = clear, onCheckedChange = { clear = it })
                Text("Delete all stored readings first", style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = {
                    scope.launch {
                        val c = context.container
                        if (clear) withContext(Dispatchers.IO) { c.database.clearAllTables() }
                        val device = cgm.restart(scenario, seed, speed)
                        c.controller.note("Mock: started “${scenario.label}” as ${device.label}")
                        c.controller.selectDevice(device)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Start as a new sensor") }
        }
    }

    // Inject one reading.
    var mmol by rememberSaveable { mutableFloatStateOf(3.5f) }
    var severe by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Inject a reading", style = MaterialTheme.typography.titleSmall)
            Text("${mmol.toDouble().mmolText()} mmol/L", style = MaterialTheme.typography.headlineSmall)
            Slider(value = mmol, onValueChange = { mmol = (it * 10).roundToInt() / 10f }, valueRange = 2.2f..22.2f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = severe, onCheckedChange = { severe = it })
                Text("Sensor malfunction (severe — value greyed)", style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = {
                    cgm.inject((mmol * MGDL_PER_MMOL).roundToInt(), if (severe) ScenarioEngine.SENSOR_MALFUNCTION else 0)
                    context.container.controller.note("Mock: next reading will be ${mmol.toDouble().mmolText()} mmol/L" + if (severe) " (malfunction)" else "")
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Send as the next reading") }
            Text(
                (if (info.injected > 0) "${info.injected} waiting. " else "") +
                    "It replaces the next record the sensor stores — within a minute when live.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Text(
        "Mock build: no Bluetooth, nothing here touches a real sensor. Server uploads (if set up) always " +
            "use the user name “${Flavor.UPLOAD_USER}”.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
