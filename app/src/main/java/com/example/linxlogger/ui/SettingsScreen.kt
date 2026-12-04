package com.example.linxlogger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.linxlogger.BuildConfig
import com.example.linxlogger.power.PowerStatus

/** Tab 3: general settings — background running for now; more settings land here later. */
@Composable
fun SettingsScreen(powerStatus: PowerStatus, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Background running", style = MaterialTheme.typography.titleSmall)
        PowerCard(powerStatus)

        HorizontalDivider()
        Text(
            "LinxLogger ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
