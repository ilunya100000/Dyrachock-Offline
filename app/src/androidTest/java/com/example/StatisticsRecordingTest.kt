package com.example

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.database.AppDatabase
import com.example.viewmodel.DurakViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StatisticsRecordingTest {
    @Test fun forfeitedGameRecordsItsOwnMetadataOnceAndNextMatchDoesNotOverwriteIt() = runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as Application
        val db=AppDatabase.getDatabase(app)
        val before=db.gameStatDao().getAllStats().first().map { it.id }.toSet()
        val store=ViewModelStore()
        lateinit var model: DurakViewModel
        try {
            instrumentation.runOnMainSync { model=DurakViewModel(app);store.put("recording",model) }
            withTimeout(10000) { while(model.currentScreen.value != DurakViewModel.Screen.MAIN_MENU) delay(20) }
            instrumentation.runOnMainSync {
                model.setOfflineDeckOption(DurakViewModel.OfflineDeckOption.DECK_52)
                model.setOfflineSubMode(DurakViewModel.OfflineSubMode.TRANSFER)
                model.setDifficulty(false)
                model.startOfflineMatch()
                model.forfeitMatch()
                model.forfeitMatch() // Returning from the menu must not duplicate the record.
                model.setOfflineDeckOption(DurakViewModel.OfflineDeckOption.DECK_36)
                model.setOfflineSubMode(DurakViewModel.OfflineSubMode.CLASSIC)
                model.startOfflineMatch()
            }
            val recorded=withTimeout(10000) { db.gameStatDao().getAllStats().first { stats -> stats.any { it.id !in before } } }.single { it.id !in before }
            assertEquals("OFFLINE",recorded.mode);assertEquals("LOST",recorded.result)
            assertEquals("FORFEIT",recorded.endReason);assertEquals("TRANSFER",recorded.ruleSet)
            assertEquals(2,recorded.playerCount);assertEquals(52,recorded.deckSize)
            assertTrue(recorded.durationSeconds>=1);assertEquals("Bot",recorded.opponentName)
            assertTrue(recorded.matchLogRu.isNotBlank());assertTrue(recorded.matchLogEn.isNotBlank())
            assertEquals(1,db.gameStatDao().getAllStats().first().count { it.id !in before })
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            // Remove only the record created by this test; never clear existing history.
            withContext(Dispatchers.IO) {
                db.gameStatDao().getAllStats().first().filter { it.id !in before }.forEach { record ->
                    db.openHelper.writableDatabase.execSQL("DELETE FROM game_stats WHERE id = ?",arrayOf(record.id))
                }
            }
        }
    }
}
