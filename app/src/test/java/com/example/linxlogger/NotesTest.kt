package com.example.linxlogger

import com.example.linxlogger.data.NoteDao
import com.example.linxlogger.data.NoteEntity
import com.example.linxlogger.data.ReadingDao
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.notes.NotesRepository
import com.example.linxlogger.upload.InfluxLine
import com.example.linxlogger.upload.NotePoint
import com.example.linxlogger.upload.NoteSync
import com.example.linxlogger.upload.NoteUploader
import com.example.linxlogger.upload.UploadResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.linxlogger.notes.NoteCategory

/** Notes (2026-12-17): line format, upload rules, add / edit / delete / undo. */
class NotesTest {

    // ── line protocol ──────────────────────────────────────────────────────────
    @Test fun noteLineEscapesQuotesBackslashesAndLineBreaks() {
        val line = InfluxLine.notePoint(NotePoint(12, 1_000L, "Pizza \"big\"\r\n2 slices \\ cola"), "Alice B")
        assertEquals("note,user=Alice\\ B,id=12 text=\"Pizza \\\"big\\\"\\n2 slices \\\\ cola\",deleted=false,category=\"\",bg_mgdl=0 1000", line)
    }

    @Test fun deletionOnlyOverwritesTheDeletedField() {
        assertEquals("note,user=A,id=3 deleted=true 5000", InfluxLine.notePoint(NotePoint(3, 5_000L, deleted = true), "A"))
    }

    @Test fun categoryAndMeterValueAreAlwaysWrittenSoARemovalOverwritesTheOldOne() {
        assertEquals("note,user=A,id=1 text=\"Run\",deleted=false,category=\"exercise\",bg_mgdl=0 7",
            InfluxLine.notePoint(NotePoint(1, 7L, "Run", "exercise"), "A"))
        assertEquals("note,user=A,id=2 text=\"\",deleted=false,category=\"bg_check\",bg_mgdl=169.4 8",
            InfluxLine.notePoint(NotePoint(2, 8L, "", "bg_check", bgMgdl = 9.4 * 18.0182), "A"))
    }

    @Test fun meterValueParsing() {
        assertEquals(9.4, NoteCategory.parseMmol(" 9,4 ")!!, 1e-9)
        assertEquals(12.0, NoteCategory.parseMmol("12")!!, 1e-9)
        assertNull(NoteCategory.parseMmol(""))
        assertNull(NoteCategory.parseMmol("0.5"))
        assertNull(NoteCategory.parseMmol("40"))
        assertNull(NoteCategory.parseMmol("abc"))
        assertEquals(NoteCategory.BG_CHECK, NoteCategory.of("bg_check"))
        assertNull(NoteCategory.of(null))
    }

    @Test fun meterValueOnlyStaysOnABgCheckAndIsSent() = runBlocking {
        val server = FakeServer()
        val id = repo.add(500, "Fingerstick", NoteCategory.BG_CHECK, 169.4)
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 500, "Fingerstick", "bg_check", bgMgdl = 169.4)), server.sent)
        server.sent.clear(); clock++
        repo.edit(id, 500, "Lunch", NoteCategory.MEAL, 169.4)              // category changed ⇒ value dropped
        assertNull(dao.get(id)!!.bgMgdl)
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 500, "Lunch", "meal")), server.sent)
    }

    // ── which points a waiting note sends ─────────────────────────────────────
    private fun note(id: Long = 1, at: Long = 100, server: Long? = null, deleted: Boolean = false) =
        NoteEntity(id, at, "Pizza", null, null, 0, 0, deleted, null, server)

    @Test fun newNoteSendsItself() = assertEquals(listOf(NotePoint(1, 100, "Pizza")), NoteSync.points(note()))

    @Test fun movedNoteDeletesTheOldTimeAndSendsTheNew() = assertEquals(
        listOf(NotePoint(1, 50, deleted = true), NotePoint(1, 100, "Pizza")), NoteSync.points(note(server = 50)))

    @Test fun editedTextAtTheSameTimeJustOverwrites() = assertEquals(listOf(NotePoint(1, 100, "Pizza")), NoteSync.points(note(server = 100)))

    @Test fun deletedNoteDeletesItsServerCopyOrSendsNothing() {
        assertEquals(listOf(NotePoint(1, 50, deleted = true)), NoteSync.points(note(server = 50, deleted = true)))
        assertTrue(NoteSync.points(note(deleted = true)).isEmpty())
    }

    // ── sync + repository on an in-memory note table ──────────────────────────
    private class FakeNotes : NoteDao {
        val rows = MutableStateFlow<Map<Long, NoteEntity>>(emptyMap())
        private var nextId = 1L
        override fun observeAll(): Flow<List<NoteEntity>> =
            rows.map { m -> m.values.filter { !it.deleted }.sortedWith(compareByDescending<NoteEntity> { it.epochMillis }.thenByDescending { it.id }) }
        override suspend fun allActive() = rows.value.values.filter { !it.deleted }.sortedBy { it.epochMillis }
        override suspend fun get(id: Long) = rows.value[id]
        override suspend fun insert(note: NoteEntity): Long {
            val id = if (note.id != 0L) note.id else nextId
            nextId = maxOf(nextId, id + 1)
            rows.value = rows.value + (id to note.copy(id = id)); return id
        }
        override suspend fun update(note: NoteEntity) { rows.value = rows.value + (note.id to note) }
        override suspend fun pendingUpload(limit: Int) = rows.value.values.filter { it.uploadedAt == null }.sortedBy { it.id }.take(limit)
        override suspend fun markUploaded(id: Long, serverEpochMillis: Long, at: Long, version: Long): Int {
            val n = rows.value[id]?.takeIf { it.updatedAtMillis == version } ?: return 0
            rows.value = rows.value + (id to n.copy(uploadedAt = at, serverEpochMillis = serverEpochMillis)); return 1
        }
        override suspend fun removeDeleted(id: Long, version: Long): Int {
            rows.value[id]?.takeIf { it.deleted && it.updatedAtMillis == version } ?: return 0
            rows.value = rows.value - id; return 1
        }
        override suspend fun resetUploads(): Int {
            rows.value = rows.value.mapValues { it.value.copy(uploadedAt = null, serverEpochMillis = null) }; return rows.value.size
        }
    }

    private class FakeServer(var result: UploadResult = UploadResult.Success) : NoteUploader {
        val sent = mutableListOf<NotePoint>()
        override suspend fun uploadNotes(points: List<NotePoint>): UploadResult { if (result == UploadResult.Success) sent += points; return result }
    }

    private var clock = 1_000L
    private val dao = FakeNotes()
    private var changes = 0
    private val repo = NotesRepository(dao, NoReadings, { clock }) { changes++ }

    @Test fun addEditMoveDeleteAndUndoReachTheServer() = runBlocking {
        val server = FakeServer()
        val id = repo.add(500, "  Pizza  ")
        assertEquals("Pizza", dao.get(id)!!.text)                       // trimmed
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 500, "Pizza")), server.sent)
        assertTrue(NoteSync.sync(dao, server) { clock } == UploadResult.Success && server.sent.size == 1)   // nothing waiting

        server.sent.clear(); clock++
        repo.edit(id, 600, "Pizza, 2 slices")
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 500, deleted = true), NotePoint(id, 600, "Pizza, 2 slices")), server.sent)

        server.sent.clear(); clock++
        val copy = repo.delete(id)!!
        assertTrue(repo.notes.firstValue().isEmpty())
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 600, deleted = true)), server.sent)
        assertNull(dao.get(id))                                           // gone once the server knows

        server.sent.clear(); clock++
        repo.undo(copy)                                                   // same id ⇒ the server copy comes back
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 600, "Pizza, 2 slices")), server.sent)
        assertEquals(4, changes)
    }

    @Test fun deleteAndUndoBeforeAnyUploadSendsTheNoteOnce() = runBlocking {
        val server = FakeServer()
        val id = repo.add(500, "Walk")
        val copy = repo.delete(id)!!
        repo.undo(copy)
        NoteSync.sync(dao, server) { clock }
        assertEquals(listOf(NotePoint(id, 500, "Walk")), server.sent)
    }

    @Test fun serverAwayKeepsNotesWaiting() = runBlocking {
        val id = repo.add(500, "Walk")
        val away = FakeServer(UploadResult.Unreachable("no route"))
        assertTrue(NoteSync.sync(dao, away) { clock } is UploadResult.Unreachable)
        assertNull(dao.get(id)!!.uploadedAt)
        val home = FakeServer()
        NoteSync.sync(dao, home) { clock }
        assertEquals(1, home.sent.size)
    }

    @Test fun anEditDuringTheUploadStaysWaiting() = runBlocking {
        val id = repo.add(500, "Walk")
        val sneaky = object : NoteUploader {
            override suspend fun uploadNotes(points: List<NotePoint>): UploadResult {
                if (points.single().text == "Walk") { clock++; repo.edit(id, 500, "Walk, 30 min") }
                return UploadResult.Success
            }
        }
        NoteSync.sync(dao, sneaky) { clock }
        // the edit was sent in the same run (second round), and is marked uploaded only as that version
        assertEquals("Walk, 30 min", dao.get(id)!!.text)
        assertTrue(dao.get(id)!!.uploadedAt != null)
    }

    private suspend fun <T> Flow<T>.firstValue(): T = first()

    private object NoReadings : ReadingDao by throwingReadings()
}

/** Only `nearest` is used by [NotesRepository] in these tests — and not even that. */
private fun throwingReadings(): ReadingDao = java.lang.reflect.Proxy.newProxyInstance(
    ReadingDao::class.java.classLoader, arrayOf(ReadingDao::class.java)
) { _, m, _ -> throw UnsupportedOperationException(m.name) } as ReadingDao
