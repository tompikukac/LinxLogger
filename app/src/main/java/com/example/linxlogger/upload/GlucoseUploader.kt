package com.example.linxlogger.upload

import com.example.linxlogger.ble.Trend

/** One reading ready for upload (backend-neutral). */
data class UploadItem(val epochMillis: Long, val mgdl: Double, val trend: Trend)

/** Transport abstraction — the backend (Nightscout today) must stay swappable. */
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
    /** 401/403 bad secret, 4xx bad request → stop until the config changes. */
    data class PermanentError(val message: String) : UploadResult
}
