package com.example.linxlogger.notes

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.NoteDao
import com.example.linxlogger.data.NoteEntity
import com.example.linxlogger.data.ReadingDao
import kotlinx.coroutines.flow.Flow

/**
 * Notes (2026-12-17): add, edit, delete (with Undo) and the list; every change is uploaded by the next sync
 * ([onChanged] nudges it). The glucose value at a note's time comes from the stored readings (raw readings,
 * so the last 90 days).
 */
class NotesRepository(
    private val dao: NoteDao,
    private val readings: ReadingDao,
    private val now: () -> Long = System::currentTimeMillis,
    private val onChanged: () -> Unit,
) {
    constructor(dao: NoteDao, readings: ReadingDao, onChanged: () -> Unit) : this(dao, readings, System::currentTimeMillis, onChanged)

    val notes: Flow<List<NoteEntity>> = dao.observeAll()

    /** [bgMgdl] is kept only for a [NoteCategory.BG_CHECK] note. */
    suspend fun add(epochMillis: Long, text: String, category: NoteCategory? = null, bgMgdl: Double? = null): Long {
        val t = now()
        return dao.insert(NoteEntity(epochMillis = epochMillis, text = text.trim(), category = category?.key,
            bgMgdl = bgMgdl.takeIf { category == NoteCategory.BG_CHECK }, createdAtMillis = t, updatedAtMillis = t))
            .also { onChanged() }
    }

    suspend fun edit(id: Long, epochMillis: Long, text: String, category: NoteCategory? = null, bgMgdl: Double? = null) {
        val n = dao.get(id) ?: return
        dao.update(n.copy(epochMillis = epochMillis, text = text.trim(), category = category?.key,
            bgMgdl = bgMgdl.takeIf { category == NoteCategory.BG_CHECK }, updatedAtMillis = version(n), uploadedAt = null))
        onChanged()
    }

    /** Deleted at once; [undo] with the returned copy brings it back. */
    suspend fun delete(id: Long): NoteEntity? {
        val n = dao.get(id) ?: return null
        dao.update(n.copy(deleted = true, updatedAtMillis = version(n), uploadedAt = null))
        onChanged()
        return n
    }

    suspend fun undo(note: NoteEntity) {
        val current = dao.get(note.id)
        if (current != null) dao.update(current.copy(deleted = false, updatedAtMillis = version(current), uploadedAt = null))
        // Already gone (its deletion was uploaded): back with the same id, so its server copy is simply restored.
        else dao.insert(note.copy(deleted = false, updatedAtMillis = now(), uploadedAt = null, serverEpochMillis = null))
        onChanged()
    }

    /** Glucose (mmol/L) of the reading closest to [epochMillis] within ±5 min, null if none is stored. */
    suspend fun glucoseAt(epochMillis: Long): Double? =
        readings.nearest(epochMillis, epochMillis - WINDOW_MS, epochMillis + WINDOW_MS)?.let { it.mgdl / MGDL_PER_MMOL }

    /** A newer version stamp than [n]'s, even within the same millisecond. */
    private fun version(n: NoteEntity) = maxOf(now(), n.updatedAtMillis + 1)

    companion object {
        const val WINDOW_MS = 5 * 60_000L
        const val MAX_LENGTH = 1000
    }
}
