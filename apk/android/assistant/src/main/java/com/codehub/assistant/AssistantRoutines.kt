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
