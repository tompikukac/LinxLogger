package com.example.linxlogger.device

import android.content.Context
import androidx.datastore.preferences.core.edit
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

    val saved: Flow<CgmDevice?> = context.deviceDataStore.data.map { prefs ->
        prefs[keyMac]?.let { CgmDevice(it, prefs[keyName]) }
    }

    suspend fun current(): CgmDevice? = saved.first()

    suspend fun save(device: CgmDevice) {
        context.deviceDataStore.edit { prefs ->
            prefs[keyMac] = device.mac
            if (device.name != null) prefs[keyName] = device.name else prefs.remove(keyName)
        }
    }

    suspend fun clear() {
        context.deviceDataStore.edit { it.clear() }
    }
}
