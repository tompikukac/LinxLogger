package com.example.linxlogger.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A note: a time and a text (user 2026-12-17), shown on the chart and in the Notes tab and uploaded to InfluxDB
 * (measurement `note`) for Grafana. [category]: a [com.example.linxlogger.notes.NoteCategory] key or null (= Other);
 * [bgMgdl]: the meter value of a "BG check" note (mg/dL like the readings, null = none; v7, 2026-12-17).
 *
 * Upload state, like the readings: [uploadedAt] null = waiting. [serverEpochMillis] = the time the server has this
 * note at (null = not on the server): when the time is changed or the note deleted, the server copy at that time
 * is marked deleted. A deleted note stays here, [deleted], until its deletion reached the server.
 * [updatedAtMillis] doubles as a version: an upload only marks the row it read (an edit meanwhile stays waiting).
 */
@Entity(tableName = "notes", indices = [Index("epochMillis"), Index("uploadedAt")])
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochMillis: Long,
    val text: String,
    val category: String? = null,
    val bgMgdl: Double? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deleted: Boolean = false,
    val uploadedAt: Long? = null,
    val serverEpochMillis: Long? = null,
)
