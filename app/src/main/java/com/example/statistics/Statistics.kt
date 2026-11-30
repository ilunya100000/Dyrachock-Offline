package com.example.statistics

import com.example.database.GameStat
import java.util.Calendar

enum class StatsPeriod(val days: Int?) { ALL(null), WEEK(7), MONTH(30), QUARTER(90) }
data class StatsFilter(val period: StatsPeriod = StatsPeriod.ALL, val mode: String? = null, val ruleSet: String? = null, val result: String? = null, val query: String = "")
data class TrendPoint(val timestamp: Long, val winRate: Float, val games: Int)
data class StatsSummary(
    val total: Int, val wins: Int, val losses: Int, val draws: Int,
    val winRate: Float?, val bestWinStreak: Int, val currentWinStreak: Int,
    val totalSeconds: Long, val timedGames: Int, val averageSeconds: Long?,
    val recentWinRate: Float?, val previousWinRate: Float?, val trend: List<TrendPoint>
)

object Statistics {
    /** Periods include today and the preceding local calendar days; no fake old metadata. */
    fun filter(records: List<GameStat>, filter: StatsFilter, now: Long = System.currentTimeMillis()): List<GameStat> {
        val since = filter.period.days?.let { days -> Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -(days - 1))
        }.timeInMillis }
        return records.filter { stat ->
            stat.timestamp <= now && (since == null || stat.timestamp >= since) &&
                (filter.mode == null || stat.mode == filter.mode) &&
                (filter.ruleSet == null || stat.ruleSet == filter.ruleSet) &&
                (filter.result == null || stat.result == filter.result) &&
                (filter.query.isBlank() || stat.opponentName.contains(filter.query.trim(), ignoreCase = true))
        }.sortedWith(compareByDescending<GameStat> { it.timestamp }.thenByDescending { it.id })
    }
    fun summarize(records: List<GameStat>): StatsSummary {
        val games = records.filter { it.result in listOf("WON", "LOST", "DRAW") }
            .sortedWith(compareBy<GameStat> { it.timestamp }.thenBy { it.id })
        val wins = games.count { it.result == "WON" }; val losses = games.count { it.result == "LOST" }
        val timed = games.filter { it.durationSeconds > 0 }
        var best = 0; var streak = 0
        games.forEach { if (it.result == "WON") { streak++; best = maxOf(best, streak) } else streak = 0 }
        fun rate(list: List<GameStat>): Float? = if (list.isEmpty()) null else list.count { it.result == "WON" } * 100f / list.size
        // The same last-ten window for every point, including draws in the denominator.
        val trend = games.mapIndexed { index, game ->
            val window = games.subList(maxOf(0, index - 9), index + 1)
            TrendPoint(game.timestamp, rate(window)!!, window.size)
        }.takeLast(30)
        return StatsSummary(games.size, wins, losses, games.count { it.result == "DRAW" }, rate(games), best, streak,
            timed.sumOf { it.durationSeconds }, timed.size, if (timed.isEmpty()) null else timed.sumOf { it.durationSeconds } / timed.size,
            rate(games.takeLast(10)), rate(games.dropLast(10).takeLast(10)), trend)
    }
}
