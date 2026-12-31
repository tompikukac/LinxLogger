package com.example.linxlogger.data.meals

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.example.linxlogger.stats.MealMetrics
import com.example.linxlogger.stats.MealResponse
import kotlinx.coroutines.flow.Flow

/**
 * M22 (2026-12-31, user: "the most valuable data"): how glucose answered each meal note, in its own database file
 * `meals.db` — independent of the 90-day roll-up of the raw readings (M9), so the food values stay. Filled by
 * [MealResponseJob] while the raw readings exist. Not uploaded (user, 2026-12-31). No backup, like the main database.
 *
 * Every version bump needs a Migration; never fallbackToDestructiveMigration.
 */
@Database(entities = [MealResponseEntity::class], version = 1, exportSchema = true)
abstract class MealsDatabase : RoomDatabase() {
    abstract fun dao(): MealResponseDao

    companion object {
        const val NAME = "meals.db"

        @Volatile private var instance: MealsDatabase? = null

        fun get(context: Context): MealsDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, MealsDatabase::class.java, NAME).build().also { instance = it }
        }
    }
}

/** One meal note's response; the foods are read from [noteText] when shown (so parser fixes reach old meals too). */
@Entity(tableName = "meal_responses")
data class MealResponseEntity(
    @PrimaryKey val noteId: Long,
    val epochMillis: Long,
    val noteText: String,
    /** The note version this was computed from (an edit ⇒ evaluated again while the raw readings exist). */
    val noteUpdatedAt: Long,
    /** [MealMetrics.Status.key]. */
    val status: String,
    val startMmol: Double?,
    val peakMmol: Double?,
    val peakAfterMin: Int?,
    val aboveStartMin: Int?,
    val backMin: Int?,
    val loadMmolH: Double?,
    /** [MealResponse.curveText]: every 5 min from −30 min to +4 h. */
    val curve: String,
    val computedAtMillis: Long,
) {
    fun metrics() = MealMetrics(
        MealMetrics.Status.of(status), startMmol, peakMmol, peakAfterMin, aboveStartMin, backMin, loadMmolH,
        MealResponse.parseCurve(curve),
    )

    companion object {
        fun of(noteId: Long, epochMillis: Long, text: String, version: Long, m: MealMetrics, now: Long) = MealResponseEntity(
            noteId, epochMillis, text, version, m.status.key, m.start, m.peak, m.peakAfterMin, m.aboveStartMin, m.backMin,
            m.load, MealResponse.curveText(m.curve), now,
        )
    }
}

@Dao
interface MealResponseDao {
    @Query("SELECT * FROM meal_responses ORDER BY epochMillis") fun observeAll(): Flow<List<MealResponseEntity>>
    @Query("SELECT * FROM meal_responses ORDER BY epochMillis") suspend fun all(): List<MealResponseEntity>
    @Query("SELECT * FROM meal_responses WHERE noteId = :noteId") suspend fun get(noteId: Long): MealResponseEntity?
    @Upsert suspend fun upsert(row: MealResponseEntity)
    @Query("DELETE FROM meal_responses WHERE noteId = :noteId") suspend fun delete(noteId: Long)
    @Query("SELECT COUNT(*) FROM meal_responses") suspend fun count(): Int
}
