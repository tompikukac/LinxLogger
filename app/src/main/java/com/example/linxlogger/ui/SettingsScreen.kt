package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.linxlogger.device.IdlePolicy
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
    ALARMS("Alarms"), WATCH("Watch alerts"), SERVER("Server upload"), POWER("Background running"), PAUSE("Pause without sensor"), STORAGE("Storage")
}

/**
 * Settings tab: the sensor section, then a short menu (Alarms · Server upload · Background running ·
 * Storage) whose rows show a one-line summary and open a [SettingsSubPage].
 */
@Composable
fun SettingsScreen(
    sensor: @Composable () -> Unit,
    ui: SettingsUiState,
    powerStatus: PowerStatus,
    alarmPermissions: AlarmPermissions,
    onOpen: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
    /** Extra rows of this build (the mock build's "Mock data", M19); nothing in the real build. */
    extraRows: @Composable () -> Unit = {},
) {
    val alarmSettings = ui.alarmSettings
    val storage = ui.storage
    val sync = ui.sync
    val now = System.currentTimeMillis()
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Sensor", style = MaterialTheme.typography.titleSmall)
        sensor()

        Text("Settings", style = MaterialTheme.typography.titleSmall)
        run {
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
            MenuRow(
                SettingsPage.WATCH.label,
                if (alarmSettings == null) "…" else SettingsSummary.watch(alarmSettings),
            ) { onOpen(SettingsPage.WATCH) }
            val config = sync.config
            MenuRow(
                SettingsPage.SERVER.label,
                if (config == null) "Off — tap to set up InfluxDB" else "${config.userName} · ${SyncStatusText.line(sync, now)}",
                problem = SyncStatusText.isProblem(sync),
            ) { onOpen(SettingsPage.SERVER) }
            MenuRow(
                SettingsPage.POWER.label,
                if (powerStatus.androidOk) "Allowed ✓" else "Readings may stop when the screen is off — tap to fix",
                problem = !powerStatus.androidOk,
            ) { onOpen(SettingsPage.POWER) }
            MenuRow(
                SettingsPage.PAUSE.label,
                SettingsSummary.pause(ui.pauseAfterDays, ui.pausedSince?.let(::pausedDate)),
            ) { onOpen(SettingsPage.PAUSE) }
            MenuRow(
                SettingsPage.STORAGE.label,
                SettingsSummary.storage(storage.raw, storage.hourly),
            ) { onOpen(SettingsPage.STORAGE) }
            extraRows()
        }

        // Which build is installed (2026-12-24): version, commit it was built from ("+" = with uncommitted changes)
        // and when it was installed — tells at a glance whether a phone has the latest build.
        val context = androidx.compose.ui.platform.LocalContext.current
        val installed = remember {
            runCatching {
                val at = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
                java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(at)
            }.getOrNull()
        }
        Text(
            listOfNotNull("LinxLogger ${BuildConfig.VERSION_NAME}", BuildConfig.GIT_COMMIT, installed?.let { "installed $it" })
                .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}

@Composable
/** One Settings entry as its own tappable card (2026-12-06, user: separate cards look nicer). */
internal fun MenuRow(title: String, summary: String, problem: Boolean = false, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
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
/** M17: Settings › Pause without sensor — the days without a sensor before monitoring pauses. */
@Composable
fun PauseCard(days: Int, pausedSince: Long?, onDays: (Int) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "When no sensor has been seen for this long — you stopped wearing one, or there is a break " +
                    "between sensors — LinxLogger stops running in the background: no notification, no alarms, " +
                    "no battery use. Your readings stay on the phone.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Stepper(
                "Pause after", "$days ${if (days == 1) "day" else "days"}",
                canDown = days > IdlePolicy.MIN_DAYS, canUp = days < IdlePolicy.MAX_DAYS,
                onDown = { onDays(days - 1) }, onUp = { onDays(days + 1) },
            )
            Text(
                "To continue, insert a new sensor, let the Linx app connect it, then open LinxLogger — " +
                    "it picks the new sensor up by itself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (pausedSince != null) Text(
                "Paused now — no sensor since ${pausedDate(pausedSince)}.",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun StorageCard(storage: StorageStats) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${storage.raw} readings, one per minute (last 90 days)", style = MaterialTheme.typography.bodyMedium)
            Text("${storage.hourly} hourly summaries (older)", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Readings older than 90 days are summarised per hour — average, lowest and highest value, " +
                    "and the minutes in each range, so time in range stays exact. About 1 MB per year.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
