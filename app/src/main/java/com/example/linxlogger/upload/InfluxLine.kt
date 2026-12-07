package com.example.linxlogger.upload

import com.example.linxlogger.ble.MGDL_PER_MMOL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * InfluxDB 2.x line protocol and write responses (M12a, pure, unit-tested).
 *
 * One point per reading:
 * `glucose,user=Alice sgv_mgdl=92i,mmol=5.1,direction="Flat",status=0i,warning=0i 1764799358000`
 * Same measurement + tags + timestamp ⇒ InfluxDB overwrites, so re-sending never duplicates.
 */
object InfluxLine {
    const val MEASUREMENT = "glucose"

    /** One reading as a line (timestamp in ms ⇒ write with `precision=ms`). */
    fun point(item: UploadItem, user: String): String {
        val mmol = String.format(Locale.US, "%.1f", item.mgdl / MGDL_PER_MMOL)   // as displayed
        return "$MEASUREMENT,user=${escapeTag(user)} " +
            "sgv_mgdl=${item.mgdl.roundToInt()}i,mmol=$mmol," +
            "direction=\"${escapeString(UploadHttp.direction(item.trend))}\"," +
            "status=${item.status}i,warning=${item.warning}i ${item.epochMillis}"
    }

    fun body(items: List<UploadItem>, user: String): String = items.joinToString("\n") { point(it, user) }

    /** Tag values: backslash-escape commas, equals signs and spaces. */
    fun escapeTag(value: String): String = buildString {
        for (c in value) {
            if (c == ',' || c == '=' || c == ' ' || c == '\\') append('\\')
            append(c)
        }
    }

    /** String field values: backslash-escape double quotes and backslashes. */
    fun escapeString(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")

    /** `{base}api/v2/write?org=…&bucket=…&precision=ms` ([base] ends with a slash). */
    fun writeUrl(config: UploadConfig): String =
        "${config.serverUrl}api/v2/write?org=${encode(config.organisation)}&bucket=${encode(config.bucket)}&precision=ms"

    private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** HTTP status of a write → result. Messages say what to check; they never contain the token. */
    fun resultFor(httpCode: Int): UploadResult = when (httpCode) {
        in 200..299 -> UploadResult.Success
        401 -> UploadResult.PermanentError("Token not accepted — check the write token")
        403 -> UploadResult.PermanentError("Token can't write to this bucket — check the token")
        404 -> UploadResult.PermanentError("Organisation or bucket not found — check both names")
        400 -> UploadResult.PermanentError("Server rejected the data (HTTP 400)")
        413 -> UploadResult.RetryableError("Batch too large (HTTP 413)")
        else -> UploadHttp.resultFor(httpCode)
    }
}
