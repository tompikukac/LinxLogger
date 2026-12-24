package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ui.theme.OnTitleBar
import com.example.linxlogger.ui.theme.TitleBar
import java.util.*

// Event log: full screen from Settings (split from SensorScreen.kt, M15 item 17).

/** Full-screen event log (from Settings → Event log); Back or the arrow returns. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun EventLogScreen(log: List<String>, onBack: () -> Unit, measurement: MeasurementStyle, onRefresh: (() -> Unit)? = null) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            LinxTopBar(
                title = "Event log",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                // "Refresh now" (poll at once) lives here since 2026-12-06 — only while connected.
                actions = {
                    if (onRefresh != null) TextButton(
                        onClick = onRefresh,
                        colors = ButtonDefaults.textButtonColors(contentColor = measurement.content ?: OnTitleBar)
                    ) { Text("Refresh now") }
                },
                // Same colour as the tabs (burgundy only without a reading).
                containerColor = measurement.container ?: TitleBar,
                contentColor = measurement.content ?: OnTitleBar,
            )
        }
    ) { padding ->
        EventLog(log = log, modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp))
    }
}

@Composable
fun EventLog(log: List<String>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()

    LaunchedEffect(log.size) {
        if (log.isNotEmpty()) listState.animateScrollToItem(log.size - 1)
    }

    Card(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(log) { entry ->
                Text(
                    entry,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
