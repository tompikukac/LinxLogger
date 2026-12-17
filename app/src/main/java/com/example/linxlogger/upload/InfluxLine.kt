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

    /** Notes (2026-12-17): measurement `note`, one series per note (tag `id`), so two notes at one time never clash. */
    const val NOTE_MEASUREMENT = "note"

    /**
     * A note as a line: `note,user=Alice,id=12 text="Pizza",deleted=false 1764799358000`; a deletion (or the old
     * time of a moved note) is `note,user=Alice,id=12 deleted=true <old time>` — it overwrites only `deleted`, and
     * Grafana leaves such points out. Line breaks are sent as the two characters `\n` (line protocol has no
     * newline in values); Grafana shows them as " / ".
     */
    fun notePoint(note: NotePoint, user: String): String {
        val key = "$NOTE_MEASUREMENT,user=${escapeTag(user)},id=${note.id}"
        if (note.deleted) return "$key deleted=true ${note.epochMillis}"
        // category and bg_mgdl are always written (empty / 0 = none): a rewrite of the same point merges fields,
        // so a field left out would keep its old value after the category or meter value was removed.
        val bg = note.bgMgdl?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "0"
        return "$key text=\"${noteText(note.text)}\",deleted=false,category=\"${noteText(note.category ?: "")}\",bg_mgdl=$bg ${note.epochMillis}"
    }

    fun noteBody(notes: List<NotePoint>, user: String): String = notes.joinToString("\n") { notePoint(it, user) }

    private fun noteText(text: String) = escapeString(text.replace("\r", "")).replace("\n", "\\n")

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
