package com.example.linxlogger.data.meals

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.NoteDao
import com.example.linxlogger.data.RetentionDao
import com.example.linxlogger.notes.NoteCategory
import com.example.linxlogger.stats.MealMetrics
import com.example.linxlogger.stats.MealResponse
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * M22 (2026-12-31): keeps `meals.db` in step with the meal notes — evaluates each meal once its 5 h window has passed,
 * again after an edit while the raw readings still exist, and drops the rows of notes that were deleted or are no longer
 * meals. Runs before every retention roll-up (so a meal is evaluated long before its raw readings go) and when the
 * Summary / Ételek pages are shown. Idempotent and quick when nothing changed.
 */
class MealResponseJob(
    private val notes: NoteDao,
    private val retention: RetentionDao,
    private val meals: MealResponseDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Result(val evaluated: Int, val removed: Int)

    suspend fun run(): Result = lock.withLock {
        val t = now()
        val mealNotes = notes.allActive().filter { NoteCategory.of(it.category) == NoteCategory.MEAL }
        val ids = mealNotes.map { it.id }.toSet()
        var removed = 0
        for (row in meals.all()) if (row.noteId !in ids) { meals.delete(row.noteId); removed++ }
        val mealTimes = mealNotes.map { it.epochMillis }
        var evaluated = 0
        for (n in mealNotes) {
            if (n.epochMillis > t - MealResponse.READY_AFTER_MS) continue
            val existing = meals.get(n.id)
            if (existing != null && existing.noteUpdatedAt == n.updatedAtMillis) continue
            val from = n.epochMillis + MealResponse.CURVE_FROM_MIN * MealResponse.MINUTE_MS - 3 * MealResponse.MINUTE_MS
            val to = n.epochMillis + MealResponse.BACK_MIN * MealResponse.MINUTE_MS + 1
            val pts = retention.rawPoints(from, to).filter { !it.isSevere }.sortedBy { it.epochMillis }
                .map { it.epochMillis to it.mgdl / MGDL_PER_MMOL }
            if (pts.isEmpty() && existing != null && existing.epochMillis == n.epochMillis) {
                // Raw readings gone, only the text changed: keep the stored response, take the new text.
                meals.upsert(existing.copy(noteText = n.text, noteUpdatedAt = n.updatedAtMillis))
                continue
            }
            val m = if (pts.isEmpty()) MealMetrics(MealMetrics.Status.NO_DATA, null, null, null, null, null, null, emptyList())
                else MealResponse.analyze(n.epochMillis, pts, mealTimes.filter { it != n.epochMillis })
            meals.upsert(MealResponseEntity.of(n.id, n.epochMillis, n.text, n.updatedAtMillis, m, t))
            evaluated++
        }
        Result(evaluated, removed)
    }

    private companion object {
        /** The worker and a page may start it at once. */
        val lock = Mutex()
    }
}
