package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Settings → Server upload. Nightscout was removed on 2026-12-07; the InfluxDB settings (address,
 * organisation, bucket, write token, user name, test connection) come with M12a.
 */
@Composable
fun UploadCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Upload to InfluxDB + Grafana comes with the next update.", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Until then nothing is uploaded. Every reading stays on the phone (90 days in full) and is " +
                    "sent once the server is set up.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
