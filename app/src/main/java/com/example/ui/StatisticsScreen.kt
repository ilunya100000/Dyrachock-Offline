package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.database.GameStat
import com.example.statistics.*
import com.example.viewmodel.AppLanguage
import com.example.viewmodel.DurakViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun st(l: AppLanguage, ru: String, en: String, it: String, ua: String) = mpText(l, ru, en, it, ua)
private fun percent(value: Float?) = value?.let { String.format(Locale.getDefault(), "%.1f%%", it) } ?: "—"
fun statsDuration(seconds: Long): String = if (seconds <= 0) "—" else if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
private fun resultLabel(result: String, l: AppLanguage) = when(result) {
    "WON" -> st(l, "Победа", "Victory", "Vittoria", "Перемога")
    "LOST" -> st(l, "Поражение", "Defeat", "Sconfitta", "Поразка")
    "DRAW" -> st(l, "Ничья", "Draw", "Pareggio", "Нічия")
    else -> st(l, "Неизвестно", "Unknown", "Sconosciuto", "Невідомо")
}
private fun modeLabel(mode: String, l: AppLanguage) = when(mode) {
    "OFFLINE" -> st(l, "С ботом", "Solo", "In solitaria", "З ботом")
    "ONLINE" -> st(l, "Мультиплеер", "Multiplayer", "Multigiocatore", "Мультиплеєр")
    else -> "—"
}
private fun ruleLabel(rule: String, l: AppLanguage) = when(rule) {
    "CLASSIC" -> st(l, "Классический", "Classic", "Classico", "Класичний")
    "TRANSFER" -> st(l, "Переводной", "Transfer", "Trasferimento", "Перевідний")
    else -> st(l, "Не записан", "Not recorded", "Non registrato", "Не записано")
}

@Composable
fun StatsBoardScreen(viewModel: DurakViewModel, statsList: List<GameStat>) {
    val language by viewModel.appLanguage.collectAsStateWithLifecycle()
    StatisticsDashboard(statsList, language, onBack = { viewModel.navigateTo(DurakViewModel.Screen.MAIN_MENU) }, onClear = { viewModel.setClearArchiveConfirmDialogVisible(true) })
}

@Composable
fun StatisticsDashboard(records: List<GameStat>, language: AppLanguage, onBack: () -> Unit, onClear: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
        StatisticsDashboardContent(records, language, onBack, onClear)
    }
}

@Composable
private fun StatisticsDashboardContent(records: List<GameStat>, language: AppLanguage, onBack: () -> Unit, onClear: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var period by rememberSaveable { mutableStateOf(StatsPeriod.ALL.name) }
    var mode by rememberSaveable { mutableStateOf("ALL") }
    var rule by rememberSaveable { mutableStateOf("ALL") }
    var result by rememberSaveable { mutableStateOf("ALL") }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val filter = StatsFilter(StatsPeriod.valueOf(period), mode.takeUnless { it == "ALL" }, rule.takeUnless { it == "ALL" })
    val now = remember(records, period) { System.currentTimeMillis() }
    val filtered = remember(records, filter, now) { Statistics.filter(records, filter, now) }
    val summary = remember(filtered) { Statistics.summarize(filtered) }
    val archive = remember(filtered, result, query) { Statistics.filter(filtered, filter.copy(result = result.takeUnless { it == "ALL" }, query = query), now) }
    val all = st(language, "Все", "All", "Tutti", "Усі")
    val title = st(language, "Статистика", "Statistics", "Statistiche", "Статистика")
    val date = remember { SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("stats_back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = st(language,"Назад","Back","Indietro","Назад")) }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Statistics Update · 0.4-pre1", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == 0, { tab = 0 }, { Text(st(language,"Обзор","Overview","Panoramica","Огляд")) }, modifier = Modifier.testTag("stats_overview"))
            FilterChip(tab == 1, { tab = 1 }, { Text(st(language,"Архив","Archive","Archivio","Архів")) }, modifier = Modifier.testTag("stats_archive"))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(StatsPeriod.values().toList()) { item ->
                val label = when(item) {
                    StatsPeriod.ALL -> st(language,"Всё время","All time","Sempre","Увесь час")
                    StatsPeriod.WEEK -> st(language,"7 дней","7 days","7 giorni","7 днів")
                    StatsPeriod.MONTH -> st(language,"30 дней","30 days","30 giorni","30 днів")
                    StatsPeriod.QUARTER -> st(language,"90 дней","90 days","90 giorni","90 днів")
                }
                FilterChip(period == item.name, { period = item.name }, { Text(label) }, modifier = Modifier.testTag("period_${item.name}"))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatsDropdown(st(language,"Игра","Play","Gioco","Гра"), mode, listOf("ALL" to all, "OFFLINE" to modeLabel("OFFLINE",language), "ONLINE" to modeLabel("ONLINE",language)), { mode = it }, Modifier.weight(1f).testTag("stats_mode"))
            StatsDropdown(st(language,"Правила","Rules","Regole","Правила"), rule, listOf("ALL" to all, "CLASSIC" to ruleLabel("CLASSIC",language), "TRANSFER" to ruleLabel("TRANSFER",language)), { rule = it }, Modifier.weight(1f).testTag("stats_rules"))
        }
        if (tab == 0) {
            LazyColumn(Modifier.weight(1f).testTag("statistics_overview_list"), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                if (summary.total == 0) item {
                    StatsPanel {
                        Text(st(language,"Здесь начнётся твоя история","Your story starts here","La tua storia inizia qui","Тут почнеться твоя історія"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(if (records.isEmpty()) st(language,"Сыграй первую партию — показатели появятся автоматически.","Finish a match to start tracking your progress.","Completa una partita per iniziare a seguire i tuoi progressi.","Зіграй першу партію — показники з’являться автоматично.") else st(language,"За выбранный период и режим партий нет. Попробуй другие фильтры.","No matches for these filters. Try another period or mode.","Nessuna partita con questi filtri. Prova un altro periodo o modalità.","За вибраний період і режим партій немає. Спробуй інші фільтри."))
                    }
                }
                item {
                    StatsPanel {
                        Text(st(language,"Доля побед","Win rate","Percentuale di vittorie","Частка перемог"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(percent(summary.winRate), fontSize = 44.sp, fontWeight = FontWeight.Black, modifier = Modifier.testTag("stats_win_rate"))
                        Text(st(language,"Победы / все завершённые партии, включая ничьи","Wins / all recorded matches, including draws","Vittorie / tutte le partite registrate, inclusi i pareggi","Перемоги / усі завершені партії, включно з нічиїми"), fontSize = 11.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${resultLabel("WON",language)}  ${summary.wins}", color = MaterialTheme.colorScheme.primary)
                            Text("${resultLabel("LOST",language)}  ${summary.losses}")
                            Text("${resultLabel("DRAW",language)}  ${summary.draws}")
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatMetric(st(language,"Партий","Matches","Partite","Партій"), "${summary.total}", Modifier.weight(1f))
                        StatMetric(st(language,"Лучшая серия побед","Best winning streak","Migliore serie di vittorie","Найкраща серія перемог"), "${summary.bestWinStreak}", Modifier.weight(1f))
                    }
                }
                item {
                    StatsPanel {
                        Text(st(language,"Динамика игры","Performance trend","Andamento di gioco","Динаміка гри"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text(st(language,"Доля побед в последних 10 партиях на каждой точке. Показаны последние 30 точек.","Each point is the win rate over the latest 10 matches. Showing the last 30 points.","Ogni punto mostra le vittorie nelle ultime 10 partite. Sono visibili gli ultimi 30 punti.","Частка перемог в останніх 10 партіях на кожній точці. Показано останні 30 точок."), fontSize = 11.sp)
                        if (summary.trend.size < 2) Text(st(language,"Для графика нужны хотя бы две партии","At least two matches are needed for a chart","Servono almeno due partite per il grafico","Для графіка потрібні хоча б дві партії"))
                        else WinRateChart(summary.trend, language)
                        val difference = if (summary.recentWinRate != null && summary.previousWinRate != null) summary.recentWinRate - summary.previousWinRate else null
                        Text(st(language,"Последние 10: ","Latest 10: ","Ultime 10: ","Останні 10: ") + percent(summary.recentWinRate))
                        Text(if (difference == null) st(language,"Сравнение появится после 11 партий в выбранном наборе.","Comparison appears after 11 matches in the selected set.","Il confronto appare dopo 11 partite selezionate.","Порівняння з’явиться після 11 партій у вибраному наборі.") else st(language,"Изменение к предыдущим 10: ","Change vs previous 10: ","Variazione sulle 10 precedenti: ","Зміна до попередніх 10: ") + String.format(Locale.getDefault(), "%+.1f", difference) + st(language," п.п."," pp"," punti"," в.п."), fontSize = 12.sp)
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatMetric(st(language,"Текущая серия побед","Current win streak","Serie attuale","Поточна серія перемог"), "${summary.currentWinStreak}", Modifier.weight(1f))
                        StatMetric(st(language,"Средняя длительность","Average duration","Durata media","Середня тривалість"), statsDuration(summary.averageSeconds ?: 0), Modifier.weight(1f))
                    }
                }
                item {
                    StatsPanel {
                        Text(st(language,"Время за игрой","Time played","Tempo di gioco","Час у грі"), fontWeight = FontWeight.Bold)
                        Text(statsDuration(summary.totalSeconds), fontSize = 26.sp)
                        Text(st(language,"Длительность известна для ","Duration available for ","Durata disponibile per ","Тривалість відома для ") + "${summary.timedGames}/${summary.total}" + st(language," партий. Старые записи без времени не включены в среднее."," matches. Old records without duration are excluded from the average."," partite. I vecchi dati senza durata sono esclusi dalla media."," партій. Старі записи без часу не включено в середнє."), fontSize = 11.sp)
                    }
                }
                item {
                    StatsPanel {
                        Text(st(language,"По типу игры","By play type","Per tipo di gioco","За типом гри"), fontWeight = FontWeight.Bold)
                        listOf("OFFLINE", "ONLINE").forEach { type ->
                            val group = Statistics.summarize(filtered.filter { it.mode == type })
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(modeLabel(type,language))
                                Text("${group.total} · ${percent(group.winRate)}")
                            }
                        }
                        Text(st(language,"Данные старых партий сохранены. Неизвестные правила, колода и время обозначены «—» и не восстанавливаются предположениями.","Your old matches are preserved. Unknown rules, decks and durations are shown as unavailable rather than guessed.","Le vecchie partite sono conservate. Regole, mazzi e durate sconosciuti non vengono inventati.","Старі партії збережено. Невідомі правила, колоду й час не відновлюємо припущеннями."), fontSize = 11.sp)
                    }
                }
            }
        } else {
            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth().testTag("stats_search"), singleLine = true, label = { Text(st(language,"Поиск по сопернику","Search opponents","Cerca avversari","Пошук за суперником")) }, shape = RoundedCornerShape(16.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("ALL", "WON", "LOST", "DRAW")) { value -> FilterChip(result == value, { result = value }, { Text(if (value == "ALL") all else resultLabel(value,language)) }, modifier = Modifier.testTag("result_$value")) }
            }
            Text(st(language,"Найдено: ","Matches: ","Partite: ","Знайдено: ") + archive.size, fontSize = 12.sp)
            LazyColumn(Modifier.weight(1f).testTag("statistics_archive_list"), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                if (archive.isEmpty()) item { Text(st(language,"Подходящих партий пока нет","No matching matches yet","Nessuna partita corrispondente","Відповідних партій поки немає")) }
                items(archive, key = { it.id }) { game ->
                    Card(Modifier.fillMaxWidth().clickable { selectedId = game.id }.testTag("match_${game.id}"), shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(resultLabel(game.result,language), fontWeight = FontWeight.Bold, color = if (game.result == "WON") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(game.opponentName, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(date.format(Date(game.timestamp)), fontSize = 11.sp)
                            Text(modeLabel(game.mode,language) + " · " + ruleLabel(game.ruleSet,language) + " · " + statsDuration(game.durationSeconds), fontSize = 12.sp)
                            Text(st(language,"Открыть подробности и логи →","Details and logs →","Dettagli e registri →","Відкрити подробиці та логи →"), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
        TextButton(onClick = onClear, enabled = records.isNotEmpty(), modifier = Modifier.align(Alignment.End).testTag("stats_clear")) { Text(st(language,"Очистить историю…","Clear history…","Cancella cronologia…","Очистити історію…"), color = MaterialTheme.colorScheme.error) }
    }
    records.firstOrNull { it.id == selectedId }?.let { game -> MatchDetails(game, language, date) { selectedId = null } }
}

@Composable
private fun StatsDropdown(label: String, value: String, options: List<Pair<String,String>>, onValue: (String) -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) { Text("$label: ${options.first { it.first == value }.second} ▾", fontSize = 11.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { options.forEach { (key,text) -> DropdownMenuItem(text = { Text(text) }, onClick = { onValue(key); open = false }) } }
    }
}
@Composable private fun StatsPanel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f), contentColor = MaterialTheme.colorScheme.onSurface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}
@Composable private fun StatMetric(label: String, value: String, modifier: Modifier) {
    Card(modifier, shape = RoundedCornerShape(18.dp)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold); Text(label, fontSize = 12.sp) } }
}
@Composable
private fun WinRateChart(points: List<TrendPoint>, language: AppLanguage) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f)
    val description = st(language,"График доли побед: ","Win rate chart: ","Grafico vittorie: ","Графік частки перемог: ") + percent(points.first().winRate) + " → " + percent(points.last().winRate)
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.height(145.dp), verticalArrangement = Arrangement.SpaceBetween) { Text("100%",fontSize=10.sp);Text("50%",fontSize=10.sp);Text("0%",fontSize=10.sp) }
        Canvas(Modifier.weight(1f).height(145.dp).padding(start=10.dp,top=7.dp,bottom=7.dp).testTag("stats_trend").semantics { contentDescription = description }) {
            listOf(0f,.5f,1f).forEach { drawLine(grid, Offset(0f,size.height*it),Offset(size.width,size.height*it)) }
            val path = Path()
            points.forEachIndexed { i,p ->
                val x = i*size.width/(points.size-1);val y = size.height*(1-p.winRate/100)
                if(i==0)path.moveTo(x,y) else path.lineTo(x,y)
            }
            val fill=Path().apply { addPath(path);lineTo(size.width,size.height);lineTo(0f,size.height);close() }
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha=.25f),Color.Transparent)))
            drawPath(path,color,style=Stroke(3.dp.toPx()))
            points.forEachIndexed { i,p -> drawCircle(color,3.dp.toPx(),Offset(i*size.width/(points.size-1),size.height*(1-p.winRate/100))) }
        }
    }
}
@Composable
private fun MatchDetails(game: GameStat, language: AppLanguage, date: SimpleDateFormat, onClose: () -> Unit) {
    var search by rememberSaveable(game.id) { mutableStateOf("") }
    val log = if(language==AppLanguage.RU || language==AppLanguage.UA) game.matchLogRu.ifBlank { game.matchLogEn } else game.matchLogEn.ifBlank { game.matchLogRu }
    val lines = remember(log,search) { log.lineSequence().filter { it.isNotBlank() }.withIndex().filter { search.isBlank() || it.value.contains(search.trim(),true) }.toList() }
    AlertDialog(onDismissRequest = onClose, title = { Text(resultLabel(game.result,language)) }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=460.dp).testTag("match_details"), verticalArrangement=Arrangement.spacedBy(10.dp)) {
            item {
                Text(game.opponentName,fontWeight=FontWeight.Bold)
                Text(date.format(Date(game.timestamp)),fontSize=12.sp)
                Text(modeLabel(game.mode,language)+" · "+ruleLabel(game.ruleSet,language),fontSize=12.sp)
                Text(st(language,"Игроков: ","Players: ","Giocatori: ","Гравців: ") + (game.playerCount.takeIf { it>0 } ?: "—") + " · " + st(language,"Карт: ","Cards: ","Carte: ","Карт: ") + (game.deckSize.takeIf { it>0 } ?: "—"),fontSize=12.sp)
                Text(st(language,"Длительность: ","Duration: ","Durata: ","Тривалість: ")+statsDuration(game.durationSeconds),fontSize=12.sp)
                if(game.endReason=="FORFEIT") Text(st(language,"Партия покинута","Match forfeited","Partita abbandonata","Партію покинуто"),fontSize=12.sp)
                HorizontalDivider(Modifier.padding(vertical=10.dp))
                Text(st(language,"История ходов","Move history","Cronologia mosse","Історія ходів"),fontWeight=FontWeight.Bold)
            }
            if(log.isNotBlank()) {
                item { OutlinedTextField(search,{search=it},label={Text(st(language,"Поиск в логах","Search logs","Cerca nei registri","Пошук у логах"))},modifier=Modifier.fillMaxWidth().testTag("log_search"),singleLine=true) }
                items(lines,key={it.index}) { line -> Text("${line.index+1}. ${line.value}",fontSize=12.sp) }
                if(lines.isEmpty()) item { Text(st(language,"Совпадений нет","No matches","Nessuna corrispondenza","Збігів немає")) }
            } else item { Text(st(language,"Для этой партии логи не сохранены. Старые записи остаются доступны без них.","No logs were saved for this match. The record is still available.","Nessun registro salvato per questa partita. La partita rimane disponibile.","Для цієї партії логи не збережено. Запис залишається доступним.")) }
        }
    }, confirmButton = { TextButton(onClick=onClose) { Text(st(language,"Закрыть","Close","Chiudi","Закрити")) } })
}
