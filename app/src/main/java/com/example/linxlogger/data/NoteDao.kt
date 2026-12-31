package com.example.linxlogger.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    /** The notes to show (not deleted), newest first. */
    @Query("SELECT * FROM notes WHERE deleted = 0 ORDER BY epochMillis DESC, id DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    /** Every note not deleted (M22 meal responses). */
    @Query("SELECT * FROM notes WHERE deleted = 0 ORDER BY epochMillis")
    suspend fun allActive(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun get(id: Long): NoteEntity?

    /** Insert; an explicit id (Undo of a delete) keeps the note's identity on the server. */
    @Insert
    suspend fun insert(note: NoteEntity): Long

    @Update
    suspend fun update(note: NoteEntity)

    @Query("SELECT * FROM notes WHERE uploadedAt IS NULL ORDER BY id LIMIT :limit")
    suspend fun pendingUpload(limit: Int): List<NoteEntity>

    /** After a successful upload — only if the row is still the version that was sent. */
    @Query("UPDATE notes SET uploadedAt = :at, serverEpochMillis = :serverEpochMillis WHERE id = :id AND updatedAtMillis = :version")
    suspend fun markUploaded(id: Long, serverEpochMillis: Long, at: Long, version: Long): Int

    /** A deleted note whose deletion reached the server (or that never was on it) — gone for good. */
    @Query("DELETE FROM notes WHERE id = :id AND deleted = 1 AND updatedAtMillis = :version")
    suspend fun removeDeleted(id: Long, version: Long): Int

    /** New upload target: send every note again (the old target's copies are not this server's). */
    @Query("UPDATE notes SET uploadedAt = NULL, serverEpochMillis = NULL")
    suspend fun resetUploads(): Int
}
