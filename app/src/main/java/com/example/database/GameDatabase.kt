package com.example.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Index
import androidx.room.OnConflictStrategy
import androidx.room.ColumnInfo
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "game_stats", indices = [Index(value = ["matchKey"], unique = true)])
data class GameStat(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val mode: String,          // "OFFLINE", "ONLINE"
    val result: String,        // "WON", "LOST", "DRAW"
    val opponentName: String,
    val durationSeconds: Long = 0,
    val matchLogEn: String = "",
    val matchLogRu: String = "",
    @ColumnInfo(defaultValue = "'UNKNOWN'") val ruleSet: String = "UNKNOWN",
    @ColumnInfo(defaultValue = "0") val playerCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val deckSize: Int = 0,
    @ColumnInfo(defaultValue = "'UNKNOWN'") val endReason: String = "UNKNOWN",
    @ColumnInfo(defaultValue = "NULL") val matchKey: String? = null
)

@Dao
interface GameStatDao {
    @Query("SELECT * FROM game_stats ORDER BY timestamp DESC")
    fun getAllStats(): Flow<List<GameStat>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertStat(stat: GameStat)

    @Query("DELETE FROM game_stats")
    suspend fun clearAllStats()
}

@Database(entities = [GameStat::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun gameStatDao(): GameStatDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_stats ADD COLUMN ruleSet TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE game_stats ADD COLUMN playerCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE game_stats ADD COLUMN deckSize INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE game_stats ADD COLUMN endReason TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE game_stats ADD COLUMN matchKey TEXT DEFAULT NULL")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_game_stats_matchKey ON game_stats (matchKey)")
            }
        }
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "durak_database"
                )
                .addMigrations(MIGRATION_1_2)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

class GameStatRepository(private val dao: GameStatDao) {
    val allStats: Flow<List<GameStat>> = dao.getAllStats()

    suspend fun insert(stat: GameStat) {
        dao.insertStat(stat)
    }

    suspend fun clearAll() {
        dao.clearAllStats()
    }
}
