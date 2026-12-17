package com.example.linxlogger.upload

import com.example.linxlogger.ble.Trend

/** One reading ready for upload (backend-neutral). [status]/[warning] = sensor status annunciation octets. */
data class UploadItem(
    val epochMillis: Long,
    val mgdl: Double,
    val trend: Trend,
    val status: Int = 0,
    val warning: Int = 0,
)

/** Transport abstraction (InfluxDB since M12a; kept so tests can use a fake). */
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

/** One note point on the server: the note at [epochMillis], or (deleted) its deletion there. */
data class NotePoint(val id: Long, val epochMillis: Long, val text: String = "", val category: String? = null, val deleted: Boolean = false, val bgMgdl: Double? = null)

/** Notes upload (2026-12-17). Idempotent like [GlucoseUploader]: the same point again overwrites itself. */
interface NoteUploader {
    suspend fun uploadNotes(points: List<NotePoint>): UploadResult
}

/** The uploader for a saved config (M12a: InfluxDB 2.x, the only backend). */
object Uploaders {
    fun create(config: UploadConfig): InfluxUploader = InfluxUploader(config)
}
