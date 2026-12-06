package com.example.linxlogger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.linxlogger.BuildConfig
import com.example.linxlogger.StorageStats
import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmType
import com.example.linxlogger.power.PowerStatus
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.UploadConfig

/** Settings tab: sensor (connection + event log), alarms, server upload, background running, storage. */
@Composable
fun SettingsScreen(
    sensor: @Composable () -> Unit,
    powerStatus: PowerStatus,
    alarmSettings: AlarmSettings?,
    alarmPermissions: AlarmPermissions,
    onAlarmChange: (AlarmType, AlarmRule) -> Unit,
    onTestAlarm: () -> Unit,
    storage: StorageStats,
    sync: SyncStatus,
    onSaveUpload: (UploadConfig) -> Unit,
    onDisableUpload: () -> Unit,
    onTestUpload: suspend (UploadConfig) -> Result<String>,
    onUploadNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Sensor", style = MaterialTheme.typography.titleSmall)
        sensor()

        Text("Alarms", style = MaterialTheme.typography.titleSmall)
        AlarmCard(alarmSettings, alarmPermissions, onAlarmChange, onTestAlarm)

        Text("Server upload", style = MaterialTheme.typography.titleSmall)
        UploadCard(sync, onSaveUpload, onDisableUpload, onTestUpload, onUploadNow)

        Text("Background running", style = MaterialTheme.typography.titleSmall)
        PowerCard(powerStatus)

        Text("Storage on this phone", style = MaterialTheme.typography.titleSmall)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Same text size as the other cards' body text.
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

        HorizontalDivider()
        Text(
            "LinxLogger ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
