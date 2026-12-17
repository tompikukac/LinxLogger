package com.example.linxlogger.upload

import com.example.linxlogger.data.NoteDao
import com.example.linxlogger.data.NoteEntity

/**
 * Uploads waiting notes (2026-12-17), after the readings in the same [SyncWorker] run. Per note:
 * - new or edited: the note at its time; if it was on the server at another time, that copy is marked deleted;
 * - deleted: its server copy is marked deleted (nothing to send if it never got there), then the row goes.
 * A row edited while its upload was on the way stays waiting (version check in the DAO).
 */
object NoteSync {
    const val BATCH = 200

    /** The points to send for one waiting note (pure, unit-tested). */
    fun points(n: NoteEntity): List<NotePoint> {
        val old = n.serverEpochMillis
        if (n.deleted) return listOfNotNull(old?.let { NotePoint(n.id, it, deleted = true) })
        val moved = old?.takeIf { it != n.epochMillis }?.let { NotePoint(n.id, it, deleted = true) }
        return listOfNotNull(moved, NotePoint(n.id, n.epochMillis, n.text, n.category, bgMgdl = n.bgMgdl))
    }

    suspend fun sync(dao: NoteDao, uploader: NoteUploader, now: () -> Long = System::currentTimeMillis, onDone: (Int) -> Unit = {}): UploadResult {
        var done = 0
        val seen = HashSet<Pair<Long, Long>>()   // (id, version): never loop on a row that didn't change
        while (true) {
            val pending = dao.pendingUpload(BATCH).filter { seen.add(it.id to it.updatedAtMillis) }
            if (pending.isEmpty()) break
            val r = uploader.uploadNotes(pending.flatMap(::points))
            if (r != UploadResult.Success) return r
            val at = now()
            for (n in pending) {
                if (n.deleted) dao.removeDeleted(n.id, n.updatedAtMillis)
                else dao.markUploaded(n.id, n.epochMillis, at, n.updatedAtMillis)
            }
            done += pending.size
        }
        onDone(done)
        return UploadResult.Success
    }
}
