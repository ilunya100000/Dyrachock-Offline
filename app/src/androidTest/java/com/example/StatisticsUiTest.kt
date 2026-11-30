package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.database.GameStat
import com.example.ui.StatisticsDashboard
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.AppLanguage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StatisticsUiTest {
    @get:Rule val compose=createComposeRule()
    private fun history()=(1..15).map { i -> GameStat(id=i,timestamp=System.currentTimeMillis()-(15-i)*86400000L,result=if(i%3==0) "LOST" else "WON",mode=if(i%2==0)"ONLINE" else "OFFLINE",opponentName=if(i==15) "Alice" else "Bot $i",durationSeconds=i*30L,ruleSet="CLASSIC",playerCount=2,deckSize=36,matchLogRu="Атака: 6♣\nЗащита: 7♣") }
    @Test fun overviewArchiveSearchAndDetailsUseTheSameRecords() {
        compose.setContent { MyApplicationTheme { StatisticsDashboard(history(),AppLanguage.RU,{}, {}) } }
        compose.onNodeWithTag("stats_win_rate").assertTextEquals("66,7%".takeIf { java.text.DecimalFormatSymbols.getInstance().decimalSeparator==',' } ?: "66.7%")
        compose.onNodeWithTag("statistics_overview_list").performScrollToNode(hasTestTag("stats_trend"))
        compose.onNodeWithTag("stats_trend").assertExists()
        compose.onNodeWithTag("stats_archive").performClick()
        compose.onNodeWithTag("stats_search").performTextInput("Alice")
        compose.onNodeWithTag("match_15").assertIsDisplayed().performClick()
        compose.onNodeWithTag("match_details").assertIsDisplayed()
        compose.onNodeWithTag("match_details").performScrollToNode(hasTestTag("log_search"))
        compose.onNodeWithTag("log_search").performTextInput("Защита")
        compose.onNodeWithTag("match_details").performScrollToNode(hasText("2. Защита: 7♣"))
        compose.onNodeWithText("2. Защита: 7♣").assertIsDisplayed()
        compose.onNodeWithText("1. Атака: 6♣").assertDoesNotExist()
    }
    @Test fun emptyDashboardShowsNoInventedResults() {
        compose.setContent { MyApplicationTheme { StatisticsDashboard(emptyList(),AppLanguage.EN,{}, {}) } }
        compose.onNodeWithText("Your story starts here").assertIsDisplayed()
        compose.onNodeWithTag("stats_win_rate").assertTextEquals("—")
        compose.onNodeWithTag("stats_clear").assertIsNotEnabled()
    }
    @Test fun dashboardPreviewWithSampleHistory() {
        // Sample history is confined to the test process and never inserted into the app database.
        compose.setContent { MyApplicationTheme { StatisticsDashboard(history(),AppLanguage.RU,{}, {}) } }
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null),"statistics-pre1-overview.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
