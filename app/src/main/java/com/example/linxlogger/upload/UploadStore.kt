package com.example.linxlogger.upload

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.uploadDataStore by preferencesDataStore(name = "upload")

/** Last upload outcome (persisted so the status survives restarts). */
data class SyncState(
    val lastSyncedAt: Long? = null,
    val lastError: String? = null,
    val lastErrorAt: Long? = null,
    /** True when the last failure was "server not reachable" (normal away from home). */
    val unreachable: Boolean = false,
    /** Fingerprint of the config that got a permanent error — uploads stop until it changes. */
    val blockedConfig: String? = null,
)

/** Upload settings (incl. the InfluxDB write token) + state in DataStore (excluded from backup). */
class UploadStore(private val context: Context) {
    private val keyUrl = stringPreferencesKey("server_url")
    /** Nightscout's API secret (removed 2026-12-07) — only looked for to wipe old settings. */
    private val keyLegacySecret = stringPreferencesKey("api_secret")
    private val keyName = stringPreferencesKey("user_name")
    private val keyOrg = stringPreferencesKey("influx_org")
    private val keyBucket = stringPreferencesKey("influx_bucket")
    /** InfluxDB write token (M12a). DataStore is excluded from backup; never logged. */
    private val keyToken = stringPreferencesKey("influx_token")
    private val keySynced = longPreferencesKey("last_synced_at")
    private val keyError = stringPreferencesKey("last_error")
    private val keyErrorAt = longPreferencesKey("last_error_at")
    private val keyUnreachable = stringPreferencesKey("unreachable")
    private val keyBlocked = stringPreferencesKey("blocked_config")

    val config: Flow<UploadConfig?> = context.uploadDataStore.data.map(::configOf)
    val state: Flow<SyncState> = context.uploadDataStore.data.map { p ->
        SyncState(p[keySynced], p[keyError], p[keyErrorAt], p[keyUnreachable] == "1", p[keyBlocked])
    }

    suspend fun config(): UploadConfig? = config.first()
    suspend fun state(): SyncState = state.first()

    private fun configOf(p: Preferences): UploadConfig? {
        val url = p[keyUrl] ?: return null
        return UploadConfig(
            serverUrl = url,
            organisation = p[keyOrg] ?: return null,
            bucket = p[keyBucket] ?: return null,
            token = p[keyToken] ?: return null,
            userName = p[keyName] ?: return null,
        )
    }

    /** Save; returns the previous config. Clears errors (a new config gets a fresh start). */
    suspend fun save(config: UploadConfig): UploadConfig? {
        var previous: UploadConfig? = null
        context.uploadDataStore.edit { p ->
            previous = configOf(p)
            p[keyUrl] = config.serverUrl
            p[keyName] = config.userName
            p[keyOrg] = config.organisation
            p[keyBucket] = config.bucket
            p[keyToken] = config.token
            p.remove(keyError); p.remove(keyErrorAt); p.remove(keyUnreachable); p.remove(keyBlocked)
        }
        return previous
    }

    suspend fun clear() = context.uploadDataStore.edit { it.clear() }

    /** Nightscout removed (2026-12-07): wipe its settings (incl. the API secret) from the phone, once. */
    suspend fun dropNightscoutSettings(): Boolean {
        var dropped = false
        context.uploadDataStore.edit { p -> if (p.contains(keyLegacySecret)) { p.clear(); dropped = true } }
        return dropped
    }

    suspend fun recordSuccess(at: Long) = context.uploadDataStore.edit { p ->
        p[keySynced] = at
        p.remove(keyError); p.remove(keyErrorAt); p.remove(keyUnreachable); p.remove(keyBlocked)
    }

    suspend fun recordFailure(result: UploadResult, at: Long, config: UploadConfig) = context.uploadDataStore.edit { p ->
        p[keyErrorAt] = at
        p.remove(keyBlocked); p.remove(keyUnreachable)
        when (result) {
            is UploadResult.Unreachable -> { p[keyError] = result.message; p[keyUnreachable] = "1" }
            is UploadResult.RetryableError -> p[keyError] = result.message
            is UploadResult.PermanentError -> { p[keyError] = result.message; p[keyBlocked] = config.fingerprint }
            UploadResult.Success -> Unit
        }
    }
}
