package com.example.linxlogger.device

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.deviceDataStore by preferencesDataStore(name = "device")

/** Persists the chosen sensor (MAC + name) across app restarts. */
class DeviceStore(private val context: Context) {

    private val keyMac = stringPreferencesKey("mac")
    private val keyName = stringPreferencesKey("name")
    /** Session end of the saved sensor, so we know it's finished even after an app restart. */
    private val keySessionEnd = longPreferencesKey("session_end")
    /** User wants monitoring on (Connect) vs off (Disconnect). Boot restart only if on. */
    private val keyMonitoring = booleanPreferencesKey("monitoring")
    /** M17: monitoring paused because no sensor was seen since this time (null = not paused). */
    private val keyPausedSince = longPreferencesKey("paused_since")
    /** M17: days without a sensor before pausing (Settings). */
    private val keyPauseAfterDays = intPreferencesKey("pause_after_days")

    val saved: Flow<CgmDevice?> = context.deviceDataStore.data.map { prefs ->
        prefs[keyMac]?.let { CgmDevice(it, prefs[keyName]) }
    }

    suspend fun current(): CgmDevice? = saved.first()

    suspend fun save(device: CgmDevice) {
        context.deviceDataStore.edit { prefs ->
            // A different sensor has its own session — forget the old end time.
            if (!device.mac.equals(prefs[keyMac], ignoreCase = true)) prefs.remove(keySessionEnd)
            prefs[keyMac] = device.mac
            if (device.name != null) prefs[keyName] = device.name else prefs.remove(keyName)
        }
    }

    /** Session end (epoch millis) recorded for the saved sensor, if known. */
    suspend fun sessionEnd(): Long? = context.deviceDataStore.data.first()[keySessionEnd]

    /** Record the session end — only if [mac] is still the saved sensor. */
    suspend fun saveSessionEnd(mac: String, endMillis: Long) {
        context.deviceDataStore.edit { prefs ->
            if (mac.equals(prefs[keyMac], ignoreCase = true)) prefs[keySessionEnd] = endMillis
        }
    }

    /** null = never decided (first run), true = Connect, false = user pressed Disconnect. */
    suspend fun monitoringEnabled(): Boolean? = context.deviceDataStore.data.first()[keyMonitoring]

    suspend fun setMonitoringEnabled(enabled: Boolean) {
        context.deviceDataStore.edit { it[keyMonitoring] = enabled }
    }

    val pausedSince: Flow<Long?> = context.deviceDataStore.data.map { it[keyPausedSince] }
    suspend fun pausedSince(): Long? = pausedSince.first()

    suspend fun setPausedSince(since: Long?) {
        context.deviceDataStore.edit { if (since == null) it.remove(keyPausedSince) else it[keyPausedSince] = since }
    }

    val pauseAfterDays: Flow<Int> = context.deviceDataStore.data.map { it[keyPauseAfterDays] ?: IdlePolicy.DEFAULT_DAYS }
    suspend fun pauseAfterDays(): Int = pauseAfterDays.first()

    suspend fun setPauseAfterDays(days: Int) {
        context.deviceDataStore.edit { it[keyPauseAfterDays] = IdlePolicy.clampDays(days) }
    }

    suspend fun clear() {
        context.deviceDataStore.edit { it.clear() }
    }
}
