package com.example.linxlogger.upload

import com.example.linxlogger.ble.Trend

/** One reading ready for upload (backend-neutral). */
data class UploadItem(val epochMillis: Long, val mgdl: Double, val trend: Trend)

/** Transport abstraction — the backend must stay swappable (InfluxDB from M12a). */
interface GlucoseUploader {
    /** Upload a batch. Must be idempotent: re-sending the same reading is allowed. */
    suspend fun upload(readings: List<UploadItem>): UploadResult
}

sealed interface UploadResult {
    object Success : UploadResult
    /** No route / timeout / DNS — normal when away from home. */
    data class Unreachable(val message: String) : UploadResult
    /** 5xx and other temporary problems → retry with backoff. */
    data class RetryableError(val message: String) : UploadResult
    /** 401/403 bad token, 4xx bad request → stop until the config changes. */
    data class PermanentError(val message: String) : UploadResult
}

/**
 * The uploader for a saved config, or null when there is no backend for it. Nightscout was removed
 * on 2026-12-07; the InfluxDB uploader comes with M12a — until then nothing is uploaded and the
 * readings wait on the phone (marked "waiting").
 */
object Uploaders {
    @Suppress("UNUSED_PARAMETER")
    fun create(config: UploadConfig): GlucoseUploader? = null
}
