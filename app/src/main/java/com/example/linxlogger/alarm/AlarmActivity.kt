package com.example.linxlogger.alarm

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.container
import com.example.linxlogger.MainActivity
import com.example.linxlogger.ui.rangeColor
import com.example.linxlogger.ui.theme.LinxLoggerTheme
import com.example.linxlogger.ui.GlucoseRange
import com.example.linxlogger.ui.onRangeColor
import com.example.linxlogger.ui.theme.OnStale
import com.example.linxlogger.ui.theme.RangeStale
import kotlinx.coroutines.delay

/**
 * Full-screen urgent-low alarm, shown over the lock screen (full-screen intent).
 * Closes by itself when the alarm clears or is snoozed.
 */
class AlarmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        val app = application.container
        val type = intent.getStringExtra(AlarmActionReceiver.EXTRA_TYPE)
            ?.let { name -> AlarmType.entries.firstOrNull { it.name == name } } ?: AlarmType.URGENT_LOW

        setContent {
            LinxLoggerTheme {
                val state by app.alarms.state.collectAsState()
                val readings by app.controller.readings.collectAsState()
                val alarm = state.active[type]
                // Gone or snoozed elsewhere (notification button): close.
                LaunchedEffect(alarm) { if (alarm == null || alarm.snoozedUntilMillis != null) finish() }
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) { while (true) { delay(15_000); now = System.currentTimeMillis() } }

                val latest = readings.lastOrNull()
                val point = latest?.let { AlarmPoint(it.epochMillis, it.record.timeOffsetMin, it.mmol, it.record.annunciation.isSevere) }
                val fresh = point != null && now - point.epochMillis <= AlarmEvaluator.FRESH_MS
                val bg = if (fresh) rangeColor(point!!.mmol) else RangeStale
                val fg: Color = if (fresh) onRangeColor(GlucoseRange.of(point!!.mmol)) else OnStale

                Column(
                    Modifier.fillMaxSize().background(bg).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("LinxLogger", color = fg, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(type.label, color = fg, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(24.dp))
                    Text(
                        AlarmText.text(type, point, com.example.linxlogger.ble.Trend.UNKNOWN, now),
                        color = fg, fontSize = 28.sp, textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(48.dp))
                    val snoozeMin = app.alarms.settings.collectAsState().value?.get(type)?.snoozeMin
                    Button(
                        onClick = { app.alarms.snooze(type); finish() },
                        modifier = Modifier.fillMaxWidth().height(64.dp),
                    ) { Text(if (snoozeMin != null) "Snooze $snoozeMin min" else "Snooze", fontSize = 20.sp) }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            startActivity(Intent(this@AlarmActivity, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                            finish()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Open LinxLogger", color = fg) }
                }
            }
        }
    }
}
