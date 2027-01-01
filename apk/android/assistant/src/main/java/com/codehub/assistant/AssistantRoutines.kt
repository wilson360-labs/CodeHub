package com.codehub.assistant

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "assistant_routines")
data class AssistantRoutine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val command: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

internal data class AssistantRoutineStep(val index: Int, val source: String, val command: AssistantCommand)
internal data class AssistantRoutineSuggestion(val title: String, val command: String)

internal val routineSuggestions = listOf(
    AssistantRoutineSuggestion("Hora y fecha", "dime la hora; dime la fecha"),
    AssistantRoutineSuggestion("Estado del teléfono", "dime la fecha; estado de bateria"),
    AssistantRoutineSuggestion("Abrir herramientas", "abre codehub store; abre clima"),
)

internal data class AssistantRoutinePlan(val name: String, val steps: List<AssistantRoutineStep>) {
    companion object {
        fun parse(name: String, source: String): AssistantRoutinePlan? {
            val parts = AssistantCommandParser.routineSteps(source)
            if (parts.isEmpty() || parts.size > 12) return null
            val steps = parts.mapIndexed { index, raw ->
                val parsed = AssistantCommandParser.parse(raw)
                if (parsed is AssistantCommand.Unknown) return null
                AssistantRoutineStep(index, raw, parsed)
            }
            return AssistantRoutinePlan(name.take(80), steps)
        }
    }
}

@Dao
interface AssistantRoutineDao {
    @Query("SELECT * FROM assistant_routines ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AssistantRoutine>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(routine: AssistantRoutine): Long

    @Query("DELETE FROM assistant_routines WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [AssistantRoutine::class], version = 1, exportSchema = false)
abstract class AssistantDatabase : RoomDatabase() {
    abstract fun routines(): AssistantRoutineDao

    companion object {
        @Volatile private var instance: AssistantDatabase? = null
        fun get(context: Context): AssistantDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AssistantDatabase::class.java,
                "code_assistant.db",
            ).build().also { instance = it }
        }
    }
}
