package com.example.statistics

import com.example.database.GameStat
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class StatisticsTest {
    private fun game(id: Int, result: String, seconds: Long = 0, mode: String = "OFFLINE", rules: String = "UNKNOWN", timestamp: Long = id.toLong()) =
        GameStat(id=id, result=result, mode=mode, opponentName="Игрок $id", durationSeconds=seconds, ruleSet=rules, timestamp=timestamp)
    @Test fun `empty and old histories do not invent rates duration or rules`() {
        val empty = Statistics.summarize(emptyList())
        assertNull(empty.winRate);assertNull(empty.averageSeconds);assertTrue(empty.trend.isEmpty())
        val old = game(1,"WON")
        val summary = Statistics.summarize(listOf(old))
        assertEquals(100f,summary.winRate!!, .001f);assertNull(summary.averageSeconds)
        assertEquals(0,summary.timedGames)
        assertTrue(Statistics.filter(listOf(old),StatsFilter(ruleSet="CLASSIC"),100).isEmpty())
    }
    @Test fun `draws count in win rate and break streaks unknown results do not count`() {
        val summary = Statistics.summarize(listOf(game(1,"WON"),game(2,"WON"),game(3,"DRAW"),game(4,"LOST"),game(5,"WON"),game(6,"INVALID")))
        assertEquals(5,summary.total);assertEquals(3,summary.wins);assertEquals(1,summary.losses);assertEquals(1,summary.draws)
        assertEquals(60f,summary.winRate!!,.001f);assertEquals(2,summary.bestWinStreak);assertEquals(1,summary.currentWinStreak)
    }
    @Test fun `duration averages exclude missing and negative times`() {
        val summary = Statistics.summarize(listOf(game(1,"WON",60),game(2,"LOST",120),game(3,"DRAW"),game(4,"LOST",-20)))
        assertEquals(180L,summary.totalSeconds);assertEquals(90L,summary.averageSeconds);assertEquals(2,summary.timedGames)
    }
    @Test fun `filters combine period play type rules result and unicode opponent search`() {
        val now = System.currentTimeMillis()
        val records = listOf(game(1,"WON",mode="ONLINE",rules="TRANSFER",timestamp=now-1000),game(2,"LOST",mode="ONLINE",rules="TRANSFER",timestamp=now-1000),game(3,"WON",mode="OFFLINE",rules="CLASSIC",timestamp=now-1000))
        val selected = Statistics.filter(records, StatsFilter(StatsPeriod.WEEK,"ONLINE","TRANSFER","WON","ИГРОК 1"),now)
        assertEquals(listOf(1),selected.map { it.id })
        assertEquals(3,Statistics.filter(records,StatsFilter(query="  "),now).size)
        assertTrue(Statistics.filter(records,StatsFilter(query="missing"),now).isEmpty())
    }
    @Test fun `seven day filter starts at local midnight and excludes future records`() {
        val now = System.currentTimeMillis()
        val cutoff = Calendar.getInstance().apply {
            timeInMillis=now;set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0);add(Calendar.DAY_OF_YEAR,-6)
        }.timeInMillis
        val records = listOf(game(1,"WON",timestamp=cutoff),game(2,"WON",timestamp=cutoff-1),game(3,"WON",timestamp=now+1))
        assertEquals(listOf(1),Statistics.filter(records,StatsFilter(StatsPeriod.WEEK),now).map { it.id })
    }
    @Test fun `trend uses ordered last ten windows and last thirty points`() {
        val games=(1..40).map { game(it,if(it<=20) "LOST" else "WON") }.reversed()
        val summary=Statistics.summarize(games)
        assertEquals(30,summary.trend.size)
        assertEquals(0f,summary.trend.first().winRate,.001f)
        assertEquals(100f,summary.trend.last().winRate,.001f)
        assertEquals(100f,summary.recentWinRate!!,.001f)
        assertEquals(100f,summary.previousWinRate!!,.001f)
        assertEquals(20,summary.currentWinStreak)
        assertEquals(20,summary.bestWinStreak)
        val changed=Statistics.summarize((1..20).map { game(it,if(it<=10) "LOST" else "WON") })
        assertEquals(0f,changed.previousWinRate!!,.001f);assertEquals(100f,changed.recentWinRate!!,.001f)
    }
}
