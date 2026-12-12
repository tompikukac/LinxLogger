package com.example.linxlogger.alarm

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.alarmDataStore by preferencesDataStore(name = "alarms")

/** Alarm on/off, threshold, snooze and "send to watch" per type (DataStore, excluded from backup like everything else). */
class AlarmSettingsStore(private val context: Context) {
    private fun enabledKey(t: AlarmType) = booleanPreferencesKey("${t.name}_enabled")
    private fun thresholdKey(t: AlarmType) = doublePreferencesKey("${t.name}_threshold")
    private fun snoozeKey(t: AlarmType) = intPreferencesKey("${t.name}_snooze")
    private fun watchKey(t: AlarmType) = booleanPreferencesKey("${t.name}_watch")

    val settings: Flow<AlarmSettings> = context.alarmDataStore.data.map { p ->
        AlarmSettings(AlarmType.entries.associateWith { t ->
            AlarmRule(
                enabled = p[enabledKey(t)] ?: t.defaultEnabled,
                threshold = p[thresholdKey(t)] ?: t.defaultThreshold,
                snoozeMin = p[snoozeKey(t)] ?: t.defaultSnoozeMin,
                toWatch = p[watchKey(t)] ?: false,
            ).clamped(t)
        })
    }

    suspend fun save(type: AlarmType, rule: AlarmRule) {
        val r = rule.clamped(type)
        context.alarmDataStore.edit { p ->
            p[enabledKey(type)] = r.enabled
            p[thresholdKey(type)] = r.threshold
            p[snoozeKey(type)] = r.snoozeMin
            p[watchKey(type)] = r.toWatch
        }
    }
}
