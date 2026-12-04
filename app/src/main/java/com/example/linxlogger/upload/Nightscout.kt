package com.example.linxlogger.upload

import com.example.linxlogger.ble.Trend
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Nightscout `entries` document (type sgv). `sgv` is always mg/dL. */
@Serializable
data class NightscoutEntry(
    val type: String = "sgv",
    val sgv: Int,
    val date: Long,
    val dateString: String,
    val direction: String,
    val device: String,
)

@Serializable
data class NightscoutStatus(
    val status: String? = null,
    val version: String? = null,
    val settings: Settings? = null,
) {
    @Serializable
    data class Settings(val units: String? = null, val customTitle: String? = null)
}

/** Pure Nightscout mapping rules (unit-tested). */
object Nightscout {
    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")

    /** Lowercase hex SHA-1 — Nightscout's `API-SECRET` header. Never log it. */
    fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun direction(trend: Trend): String = when (trend) {
        Trend.RISING_FAST -> "DoubleUp"
        Trend.RISING -> "SingleUp"
        Trend.RISING_SLOW -> "FortyFiveUp"
        Trend.STEADY -> "Flat"
        Trend.FALLING_SLOW -> "FortyFiveDown"
        Trend.FALLING -> "SingleDown"
        Trend.FALLING_FAST -> "DoubleDown"
        Trend.UNKNOWN -> "None"
    }

    fun deviceName(userName: String) = "LinxLogger · $userName"

    fun entry(item: UploadItem, userName: String, zone: ZoneId) = NightscoutEntry(
        sgv = item.mgdl.roundToInt(),
        date = item.epochMillis,
        dateString = ISO.format(Instant.ofEpochMilli(item.epochMillis).atZone(zone)),
        direction = direction(item.trend),
        device = deviceName(userName),
    )

    /** HTTP status → result. */
    fun resultFor(httpCode: Int): UploadResult = when (httpCode) {
        in 200..299 -> UploadResult.Success
        401, 403 -> UploadResult.PermanentError("HTTP $httpCode — check the API secret")
        404 -> UploadResult.PermanentError("HTTP 404 — check the server address")
        408, 429 -> UploadResult.RetryableError("HTTP $httpCode — server busy")
        in 400..499 -> UploadResult.PermanentError("HTTP $httpCode — server rejected the upload")
        else -> UploadResult.RetryableError("HTTP $httpCode — server error")
    }

    /** Network exception → result. Connection problems are "unreachable", not errors. */
    fun resultFor(e: Exception): UploadResult = when (e) {
        is IOException -> UploadResult.Unreachable("Server not reachable (${e.javaClass.simpleName})")
        else -> UploadResult.RetryableError("Upload failed: ${e.javaClass.simpleName}")
    }
}
