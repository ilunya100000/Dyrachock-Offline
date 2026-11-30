package com.example

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.database.AppDatabase
import com.example.database.GameStat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StatisticsMigrationTest {
    @Test fun oldDatabaseMigratesWithoutLosingRecordsOrLogs() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="migration-statistics-pre1-test"
        context.deleteDatabase(name)
        val helper=FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS game_stats (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, mode TEXT NOT NULL, result TEXT NOT NULL, opponentName TEXT NOT NULL, durationSeconds INTEGER NOT NULL, matchLogEn TEXT NOT NULL, matchLogRu TEXT NOT NULL)")
                db.execSQL("INSERT INTO game_stats VALUES (42, 123456, 'OFFLINE', 'WON', 'Старый соперник', 0, 'Old log', 'Старый лог')")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase,oldVersion:Int,newVersion:Int) {}
        }).build())
        helper.writableDatabase;helper.close()
        val db=Room.databaseBuilder(context,AppDatabase::class.java,name).addMigrations(AppDatabase.MIGRATION_1_2).build()
        try {
            val old=db.gameStatDao().getAllStats().first().single()
            assertEquals(42,old.id);assertEquals("Старый соперник",old.opponentName)
            assertEquals("Старый лог",old.matchLogRu);assertEquals("Old log",old.matchLogEn)
            assertEquals("UNKNOWN",old.ruleSet);assertEquals(0,old.playerCount);assertEquals(0,old.deckSize);assertEquals("UNKNOWN",old.endReason);assertNull(old.matchKey)
            db.gameStatDao().insertStat(GameStat(mode="ONLINE",result="LOST",opponentName="Alice, Bob",durationSeconds=123,ruleSet="TRANSFER",playerCount=3,deckSize=36,endReason="FORFEIT",matchKey="same-network-match"))
            db.gameStatDao().insertStat(GameStat(mode="ONLINE",result="WON",opponentName="Duplicate after reconnect",matchKey="same-network-match"))
            val current=db.gameStatDao().getAllStats().first()
            assertEquals(2,current.size)
            val new=current.first { it.id!=42 }
            assertEquals(123L,new.durationSeconds);assertEquals("TRANSFER",new.ruleSet);assertEquals(3,new.playerCount);assertEquals(36,new.deckSize);assertEquals("FORFEIT",new.endReason)
        } finally { db.close();context.deleteDatabase(name) }
    }
}
