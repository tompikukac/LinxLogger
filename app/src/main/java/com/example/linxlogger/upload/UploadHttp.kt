package com.example.linxlogger.upload

import com.example.linxlogger.ble.Trend
import java.io.IOException

/** Backend-neutral helpers for uploaders (pure, unit-tested). */
object UploadHttp {

    /** Trend as the usual CGM direction name ("Flat", "FortyFiveUp" …), stored with each reading. */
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

    /** HTTP status → result. The text never contains credentials. */
    fun resultFor(httpCode: Int): UploadResult = when (httpCode) {
        in 200..299 -> UploadResult.Success
        401, 403 -> UploadResult.PermanentError("HTTP $httpCode — check the access token")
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
