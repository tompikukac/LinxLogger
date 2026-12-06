package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.linxlogger.BuildConfig
import com.example.linxlogger.StorageStats
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.power.PowerStatus
import com.example.linxlogger.ui.theme.OnTitleBar
import com.example.linxlogger.ui.theme.TitleBar
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText

/** Settings sub-pages (option B, 2026-12-06): each opens full screen from the menu. */
enum class SettingsPage(val label: String) {
    ALARMS("Alarms"), SERVER("Server upload"), POWER("Background running"), STORAGE("Storage")
}

/**
 * Settings tab: the sensor section, then a short menu (Alarms · Server upload · Background running ·
 * Storage) whose rows show a one-line summary and open a [SettingsSubPage].
 */
@Composable
fun SettingsScreen(
    sensor: @Composable () -> Unit,
    powerStatus: PowerStatus,
    alarmSettings: AlarmSettings?,
    alarmPermissions: AlarmPermissions,
    storage: StorageStats,
    sync: SyncStatus,
    onOpen: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = System.currentTimeMillis()
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Sensor", style = MaterialTheme.typography.titleSmall)
        sensor()

        Text("Settings", style = MaterialTheme.typography.titleSmall)
        Card(Modifier.fillMaxWidth()) {
            val alarmProblem = alarmSettings != null && (!alarmPermissions.notifications || !alarmPermissions.fullScreen)
            MenuRow(
                SettingsPage.ALARMS.label,
                when {
                    alarmSettings == null -> "…"
                    !alarmPermissions.notifications -> "Notifications are blocked — tap to fix"
                    else -> SettingsSummary.alarms(alarmSettings)
                },
                problem = alarmProblem,
            ) { onOpen(SettingsPage.ALARMS) }
            HorizontalDivider()
            val config = sync.config
            MenuRow(
                SettingsPage.SERVER.label,
                if (config == null) "Off" else "${config.userName} · ${SyncStatusText.line(sync, now)}",
                problem = SyncStatusText.isProblem(sync),
            ) { onOpen(SettingsPage.SERVER) }
            HorizontalDivider()
            MenuRow(
                SettingsPage.POWER.label,
                if (powerStatus.androidOk) "Allowed ✓" else "Readings may stop when the screen is off — tap to fix",
                problem = !powerStatus.androidOk,
            ) { onOpen(SettingsPage.POWER) }
            HorizontalDivider()
            MenuRow(
                SettingsPage.STORAGE.label,
                SettingsSummary.storage(storage.raw, storage.hourly, storage.daily),
            ) { onOpen(SettingsPage.STORAGE) }
        }

        Text(
            "LinxLogger ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}

@Composable
private fun MenuRow(title: String, summary: String, problem: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Full-screen Settings sub-page with a back arrow (system Back too), in the measurement colour. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSubPage(
    title: String,
    measurement: MeasurementStyle,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            LinxTopBar(
                title = title,
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                containerColor = measurement.container ?: TitleBar,
                contentColor = measurement.content ?: OnTitleBar,
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** Storage page content. */
@Composable
fun StorageCard(storage: StorageStats) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${storage.raw} readings, one per minute (last 14 days)", style = MaterialTheme.typography.bodyMedium)
            Text("${storage.hourly} hourly averages (14–60 days)", style = MaterialTheme.typography.bodyMedium)
            Text("${storage.daily} daily averages (older)", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Older readings are averaged automatically, keeping the lowest and highest values.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
