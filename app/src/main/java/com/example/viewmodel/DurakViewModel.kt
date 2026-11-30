package com.example.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.database.AppDatabase
import com.example.database.GameStat
import com.example.database.GameStatRepository
import com.example.engine.DurakEngine
import com.example.engine.MultiplayerDurakEngine
import com.example.model.*
import com.example.network.MultiplayerGameProtocol
import com.example.network.MultiplayerManager
import com.example.network.MultiplayerLobby
import com.example.network.MultiplayerSessionService
import com.example.network.toGameSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppLanguage { EN, RU, IT, UA }

class DurakViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val repository = GameStatRepository(db.gameStatDao())

    val gameHistory = repository.allStats.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val engine = DurakEngine()
    private val multiplayerEngine = MultiplayerDurakEngine()
    private val multiplayerManager = MultiplayerManager(application)
    private var multiplayerGameActive = false

    // Current screen
    enum class Screen {
        SPLASH,
        MAIN_MENU,
        OFFLINE_SETUP,
        MULTIPLAYER_HUB,
        GAME_TABLE,
        STATS_BOARD,
        CUSTOM_DECK
    }

    enum class OfflineDeckOption {
        DECK_36,
        DECK_52,
        CUSTOM
    }

    private val _offlineDeckOption = MutableStateFlow(OfflineDeckOption.DECK_36)
    val offlineDeckOption = _offlineDeckOption.asStateFlow()

    private val _customDeckIds = MutableStateFlow<Set<String>>(
        Suit.values().flatMap { s ->
            Rank.values().filter { r -> r.value >= 6 }.map { r -> "${s.name}_${r.name}" }
        }.toSet()
    )
    val customDeckIds = _customDeckIds.asStateFlow()

    fun setOfflineDeckOption(option: OfflineDeckOption) {
        _offlineDeckOption.value = option
    }

    fun toggleCustomDeckCard(cardId: String) {
        val current = _customDeckIds.value.toMutableSet()
        if (current.contains(cardId)) {
            // Guarantee there's at least 12 cards to play, otherwise it's invalid
            if (current.size > 12) {
                current.remove(cardId)
            }
        } else {
            current.add(cardId)
        }
        _customDeckIds.value = current
        syncHostedSettings()
    }

    private val _currentScreen = MutableStateFlow(Screen.SPLASH)
    val currentScreen = _currentScreen.asStateFlow()

    private val _splashProgress = MutableStateFlow(0f)
    val splashProgress = _splashProgress.asStateFlow()

    private val prefs = application.getSharedPreferences("durak_prefs", android.content.Context.MODE_PRIVATE)

    // Preferences & Settings
    private val _appLanguage = MutableStateFlow(
        try {
            AppLanguage.valueOf(prefs.getString("lang", AppLanguage.RU.name) ?: AppLanguage.RU.name)
        } catch (e: Exception) {
            AppLanguage.RU
        }
    )
    val appLanguage = _appLanguage.asStateFlow()

    private val _isBotHard = MutableStateFlow(false)
    val isBotHard = _isBotHard.asStateFlow()

    // Rendered game state
    private val _gameState = MutableStateFlow<GameStateSnapshot>(GameStateSnapshot())
    val gameState = _gameState.asStateFlow()

    private var hasPersistedThisGame = false
    private var matchStartedElapsed: Long? = null
    private var recordedRuleSet = "UNKNOWN"
    private var recordedPlayerCount = 0
    private var recordedDeckSize = 0
    private var recordedEndReason = "FINISHED"
    private var restoredStatisticsSession = false
    private var recordedMatchKey: String? = null
    private fun beginStatistics(transfer: Boolean, count: Int, size: Int) {
        hasPersistedThisGame = false
        recordedMatchKey = java.util.UUID.randomUUID().toString()
        matchStartedElapsed = android.os.SystemClock.elapsedRealtime()
        recordedRuleSet = if (transfer) "TRANSFER" else "CLASSIC"
        recordedPlayerCount = count
        recordedDeckSize = size
        recordedEndReason = "FINISHED"
    }

    private val _playerNickname = MutableStateFlow(prefs.getString("nickname", "Player") ?: "Player")
    val playerNickname = _playerNickname.asStateFlow()

    private val _opponentNickname = MutableStateFlow("Opponent")
    val opponentNickname = _opponentNickname.asStateFlow()

    private val _musicVolume = MutableStateFlow(prefs.getFloat("music_volume", 0.5f))
    val musicVolume = _musicVolume.asStateFlow()

    private val _sfxVolume = MutableStateFlow(prefs.getFloat("sfx_volume", 0.5f))
    val sfxVolume = _sfxVolume.asStateFlow()

    fun setMusicVolume(value: Float) {
        _musicVolume.value = value
        com.example.audio.DurakAudioManager.musicVolume = value
        prefs.edit().putFloat("music_volume", value).apply()
    }

    fun setSfxVolume(value: Float) {
        _sfxVolume.value = value
        com.example.audio.DurakAudioManager.sfxVolume = value
        prefs.edit().putFloat("sfx_volume", value).apply()
    }

    fun setPlayerNickname(name: String) {
        val trimmed = name.take(15)
        _playerNickname.value = trimmed
        prefs.edit().putString("nickname", trimmed).apply()
        if (trimmed.isNotBlank()) multiplayerManager.renameLocal(trimmed)
    }

    // Multiplayer properties
    val networkState = multiplayerManager.connectionState
    val discoveredHosts = multiplayerManager.discoveredHosts
    val localIp = multiplayerManager.localIpAddress
    val multiplayerLobby = multiplayerManager.lobby
    val localNetworkPlayerId = multiplayerManager.localPlayerId
    val canRestoreMultiplayer get() = multiplayerManager.canRestoreSession
    private val _communicationMuted = MutableStateFlow(prefs.getBoolean("communication_muted", false))
    val communicationMuted = _communicationMuted.asStateFlow()
    fun toggleCommunicationMuted() {
        _communicationMuted.value = !_communicationMuted.value
        prefs.edit().putBoolean("communication_muted", _communicationMuted.value).apply()
    }
    fun setMultiplayerReady(ready: Boolean) = multiplayerManager.setReady(ready)
    fun retryMultiplayerConnection() = multiplayerManager.retryConnection()
    fun restoreMultiplayerConnection() {
        restoredStatisticsSession = true
        _activeMode.value = GameMode.ONLINE_CLIENT
        if (multiplayerManager.restoreSavedSession()) {
            MultiplayerSessionService.start(getApplication())
            _currentScreen.value = Screen.MULTIPLAYER_HUB
        }
    }
    private fun roomSettings() = MultiplayerLobby.Settings(
        if (_mpLobbyDeckOption.value == OfflineDeckOption.DECK_52) 52 else 36,
        _mpLobbySubMode.value == OfflineSubMode.TRANSFER,
        if (_mpLobbyDeckOption.value == OfflineDeckOption.CUSTOM) _customDeckIds.value else null
    )
    private val _lobbySettingsError = MutableStateFlow(false)
    val lobbySettingsError = _lobbySettingsError.asStateFlow()
    private var customDeckReturnScreen = Screen.OFFLINE_SETUP
    fun closeCustomDeck() { syncHostedSettings(); navigateTo(customDeckReturnScreen) }
    private fun syncHostedSettings() {
        if (_activeMode.value == GameMode.ONLINE_HOST && multiplayerLobby.value != null && !multiplayerGameActive)
            _lobbySettingsError.value = !multiplayerManager.configureLobby(_mpLobbyPlayersCount.value, roomSettings())
    }
    fun returnRoomToLobby() {
        if (_activeMode.value != GameMode.ONLINE_HOST || _gameState.value.matchStatus == MatchStatus.PLAYING) return
        multiplayerGameActive = false
        multiplayerManager.returnToLobby()
        _currentScreen.value = Screen.MULTIPLAYER_HUB
    }
    fun removeRoomPlayer(id: String) {
        if (_activeMode.value != GameMode.ONLINE_HOST || id == "host") return
        if (multiplayerGameActive) {
            if (multiplayerLobby.value?.players?.any { it.id == id && !it.connected } != true) return
            multiplayerEngine.forfeit(id)
        }
        multiplayerManager.removePeer(id)
        if (multiplayerGameActive) pushMultiplayerState()
    }
    private fun roomIsPaused() = _activeMode.value != GameMode.OFFLINE &&
        (multiplayerLobby.value?.players?.any { !it.connected } == true ||
         (_activeMode.value == GameMode.ONLINE_CLIENT && networkState.value != MultiplayerManager.State.CONNECTED))
    private fun applyRoomPause() {
        if (!multiplayerGameActive) return
        val paused = roomIsPaused()
        _gameState.value = _gameState.value.copy(roomPaused = paused,
            isLocalTurn = if (paused) false else _gameState.value.isLocalTurn,
            canBito = if (paused) false else _gameState.value.canBito,
            canTake = if (paused) false else _gameState.value.canTake)
    }

    // Active mode (Offline vs Host vs Client)
    private val _activeMode = MutableStateFlow(GameMode.OFFLINE)
    val activeMode = _activeMode.asStateFlow()

    // Bot move lock to avoid triple actions during animated delay
    private val _botThinking = MutableStateFlow(false)
    val botThinking = _botThinking.asStateFlow()

    // MP Lobby Custom Configuration
    private val _mpLobbyDeckOption = MutableStateFlow(OfflineDeckOption.DECK_36)
    val mpLobbyDeckOption = _mpLobbyDeckOption.asStateFlow()

    private val _mpLobbySubMode = MutableStateFlow(OfflineSubMode.CLASSIC)
    val mpLobbySubMode = _mpLobbySubMode.asStateFlow()

    private val _mpLobbyPlayersCount = MutableStateFlow(2)
    val mpLobbyPlayersCount = _mpLobbyPlayersCount.asStateFlow()

    fun setMpLobbyDeckOption(option: OfflineDeckOption) {
        _mpLobbyDeckOption.value = option
        syncHostedSettings()
    }

    fun setMpLobbySubMode(subMode: OfflineSubMode) {
        _mpLobbySubMode.value = subMode
        syncHostedSettings()
    }

    enum class OfflineSubMode {
        CLASSIC,
        TRANSFER
    }

    private val _offlineSubMode = MutableStateFlow(OfflineSubMode.CLASSIC)
    val offlineSubMode = _offlineSubMode.asStateFlow()

    fun setOfflineSubMode(subMode: OfflineSubMode) {
        _offlineSubMode.value = subMode
    }

    fun setMpLobbyPlayersCount(count: Int) {
        if (count !in 2..6 || count < (multiplayerLobby.value?.players?.size ?: 0)) return
        _mpLobbyPlayersCount.value = count
        syncHostedSettings()
    }

    private val _showExitConfirmDialog = MutableStateFlow(false)
    val showExitConfirmDialog = _showExitConfirmDialog.asStateFlow()

    private val _showClearArchiveConfirmDialog = MutableStateFlow(false)
    val showClearArchiveConfirmDialog = _showClearArchiveConfirmDialog.asStateFlow()

    private val _showMigrationRecommendDialog = MutableStateFlow(false)
    val showMigrationRecommendDialog = _showMigrationRecommendDialog.asStateFlow()

    fun setExitConfirmDialogVisible(visible: Boolean) {
        _showExitConfirmDialog.value = visible
    }

    fun setClearArchiveConfirmDialogVisible(visible: Boolean) {
        _showClearArchiveConfirmDialog.value = visible
    }

    fun setMigrationRecommendDialogVisible(visible: Boolean) {
        _showMigrationRecommendDialog.value = visible
    }

    init {
        // Initialize AudioManager with application context and volumes
        com.example.audio.DurakAudioManager.initialize(application)
        com.example.audio.DurakAudioManager.musicVolume = _musicVolume.value
        com.example.audio.DurakAudioManager.sfxVolume = _sfxVolume.value

        // Splash screen smooth progress simulation (2.5 seconds total loading phase)
        viewModelScope.launch {
            val totalSteps = 100
            for (i in 0..totalSteps) {
                delay(25)
                _splashProgress.value = i / 100f
            }
            _currentScreen.value = Screen.MAIN_MENU
        }

        // Setup background music dynamic track state engine observer
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(_currentScreen, _gameState) { screen, state ->
                Pair(screen, state)
            }.collect { (screen, state) ->
                if (screen == Screen.GAME_TABLE && state.matchStatus == MatchStatus.PLAYING && state.deckSize == 0) {
                    com.example.audio.DurakAudioManager.startMusic(6)
                } else if (screen == Screen.CUSTOM_DECK) {
                    com.example.audio.DurakAudioManager.startMusic(8)
                } else if (screen == Screen.MAIN_MENU || screen == Screen.OFFLINE_SETUP || screen == Screen.MULTIPLAYER_HUB || screen == Screen.STATS_BOARD || screen == Screen.GAME_TABLE) {
                    com.example.audio.DurakAudioManager.startMusic(5)
                } else {
                    com.example.audio.DurakAudioManager.stopMusic()
                }
            }
        }

        // Monitor socket incoming network actions
        viewModelScope.launch {
            multiplayerManager.incomingMessages.collect { message ->
                handleNetworkMessage(message.payload, message.senderId)
            }
        }

        viewModelScope.launch {
            multiplayerManager.connectionState.collect { applyRoomPause() }
        }
        viewModelScope.launch {
            multiplayerLobby.collect { room ->
                if (room != null && _activeMode.value == GameMode.ONLINE_CLIENT) {
                    _mpLobbyPlayersCount.value = room.capacity
                    _mpLobbySubMode.value = if (room.settings.transfer) OfflineSubMode.TRANSFER else OfflineSubMode.CLASSIC
                    _mpLobbyDeckOption.value = if (room.settings.customDeckIds != null) OfflineDeckOption.CUSTOM else if (room.settings.deckSize == 52) OfflineDeckOption.DECK_52 else OfflineDeckOption.DECK_36
                }
                applyRoomPause()
            }
        }
    }

    // Dynamic runtime translation maps
    private val enTranslations = mapOf(
        "APP_TITLE" to "Dyrachok Offline",
        "PLAY_OFFLINE" to "Play Offline",
        "PLAY_ONLINE" to "Local Multiplayer",
        "BOT_SETUP_TITLE" to "Offline Match",
        "DIFFICULTY" to "Bot Difficulty",
        "EASY" to "Easy (Random)",
        "HARD" to "Hard (Analytical)",
        "START_GAME" to "Start Game",
        "P2P_TITLE" to "Local Online",
        "NSD_STATUS" to "Wi-Fi Hub Discovery",
        "HOST_LOBBY" to "Host a Lobby",
        "MY_IP" to "Your Host IP:",
        "DISCOVERY_ACTIVE" to "Searching for local hosts...",
        "TAP_TO_CONNECT" to "Tap to Connect",
        "MANUAL_CONNECT" to "Direct IP Connection",
        "ENTER_HOST_IP" to "Enter Host IP address",
        "CONNECT_BTN" to "Connect",
        "WAITING_LOBBY" to "Lobby opened. Waiting for player...",
        "DISCONNECTED" to "Disconnected",
        "CONNECTING" to "Connecting...",
        "BACK" to "Back",
        "TAKE" to "Take All",
        "BITO" to "Bito / Pass",
        "RESTART" to "Play Again",
        "MENU" to "Main Menu",
        "DECK" to "Deck",
        "TRUMP" to "Trump",
        "STATS_TITLE" to "Statistics",
        "CLEAR_STATS" to "Clear Archives",
        "EMPTY_STATS" to "No history recorded yet.",
        "GAME_LOGS" to "Battle Log",
        "TURN_PLAYER" to "Your Turn",
        "TURN_BOT" to "Bot Thinking...",
        "TURN_OPPONENT" to "Opponent's Turn",
        "WIN_TITLE" to "VICTORY!",
        "LOST_TITLE" to "DEFEAT! YOU ARE THE DURAK!",
        "DRAW_TITLE" to "DRAW GAME!",
        "DISC_TITLE" to "Opponent disconnected!",
        "EXIT_CONFIRM_TITLE" to "Exit match?",
        "EXIT_CONFIRM_DESC" to "Leaving the game now is equivalent to a loss. Are you sure you want to exit?",
        "EXIT_CONFIRM_YES" to "Exit",
        "EXIT_CONFIRM_NO" to "Stay",
        "CLEAR_CONFIRM_TITLE" to "Clear archive?",
        "CLEAR_CONFIRM_DESC" to "Are you sure you want to clear your match archive?",
        "CLEAR_CONFIRM_YES" to "Clear",
        "CLEAR_CONFIRM_NO" to "Cancel",
        "MIGRATION_RECOMMEND_TITLE" to "Recommendation",
        "MIGRATION_RECOMMEND_DESC" to "We recommend clearing the match archive, as the in-game system has changed.",
        "MIGRATION_RECOMMEND_OK" to "OK",
        "STATUS_TITLE_LABEL" to "Statistics Update",
        "CHANGELOG_BTN" to "Changelog",
        "CHANGELOG_TITLE" to "Version Changelog",
        "CHANGELOG_TEXT" to "Version 0.4-pre1 (Statistics Update)\n\n• New statistics overview: win rate, wins, losses, draws and winning streaks.\n\n• Performance chart and filters by period, play type and rules.\n\n• New archive, opponent search, match details and searchable logs.\n\n• New matches record duration, rules, player count and deck size. Existing history is preserved; unknown old data stays unavailable.\n\n• First pre-release: desktop ports and advanced game analysis are still in development.",
        "BOT_DECENT_TITLE" to "DECENT AMATEUR BOT",
        "BOT_DECENT_DESC" to "Plays casual valid combinations. Excellent for beginners looking to learn basic durak card sequencing.",
        "BOT_AI_TITLE" to "AI ANALYTICAL BOT",
        "BOT_AI_DESC" to "Defends with cold calculation. Tracks all played cards, saves trumps for endgame clutches, and prioritizes strategic discard sequences.",
        "SETTINGS" to "Settings",
        "SOUND_TAB" to "Sound",
        "LANG_TAB" to "Language",
        "MUSIC_VOL" to "Music",
        "SFX_VOL" to "Effects"
    )

    private val ruTranslations = mapOf(
        "APP_TITLE" to "Дурачок Оффлайн",
        "PLAY_OFFLINE" to "Офлайн Игра",
        "PLAY_ONLINE" to "Мультиплеер (Wi-Fi)",
        "BOT_SETUP_TITLE" to "Офлайн Настройки",
        "DIFFICULTY" to "Сложность Бота",
        "EASY" to "Легкий (Случайный)",
        "HARD" to "Сложный (Аналитик)",
        "START_GAME" to "Начать Игру",
        "P2P_TITLE" to "Локальная сеть",
        "NSD_STATUS" to "Поиск по Wi-Fi",
        "HOST_LOBBY" to "Создать Лобби",
        "MY_IP" to "Ваш IP Хоста:",
        "DISCOVERY_ACTIVE" to "Поиск хостов в сети...",
        "TAP_TO_CONNECT" to "Нажмите для подключения",
        "MANUAL_CONNECT" to "Подключение по IP",
        "ENTER_HOST_IP" to "Введите IP адрес хоста",
        "CONNECT_BTN" to "Войти",
        "WAITING_LOBBY" to "Лобби открыто. Ожидание игрока...",
        "DISCONNECTED" to "Отключено",
        "CONNECTING" to "Подключение...",
        "BACK" to "Назад",
        "TAKE" to "Взять Все",
        "BITO" to "Бито / Пас",
        "RESTART" to "Играть Снова",
        "MENU" to "Главное Меню",
        "DECK" to "Колода",
        "TRUMP" to "Козырь",
        "STATS_TITLE" to "Статистика",
        "CLEAR_STATS" to "Очистить Архив",
        "EMPTY_STATS" to "История матчей отсутствует.",
        "GAME_LOGS" to "Лог Битвы",
        "TURN_PLAYER" to "Ваш Ход",
        "TURN_BOT" to "Бот думает...",
        "TURN_OPPONENT" to "Ход Оппонента",
        "WIN_TITLE" to "ПОБЕДА!",
        "LOST_TITLE" to "ПОРАЖЕНИЕ! ВЫ ДУРАК!",
        "DRAW_TITLE" to "НИЧЬЯ!",
        "DISC_TITLE" to "Оппонент отключился!",
        "EXIT_CONFIRM_TITLE" to "Выйти из игры?",
        "EXIT_CONFIRM_DESC" to "Выход из партии равносилен поражению. Вы точно хотите выйти?",
        "EXIT_CONFIRM_YES" to "Выйти",
        "EXIT_CONFIRM_NO" to "Остаться",
        "CLEAR_CONFIRM_TITLE" to "Очистить архив?",
        "CLEAR_CONFIRM_DESC" to "Вы точно хотите очистить архив битв?",
        "CLEAR_CONFIRM_YES" to "Очистить",
        "CLEAR_CONFIRM_NO" to "Отмена",
        "MIGRATION_RECOMMEND_TITLE" to "Рекомендация",
        "MIGRATION_RECOMMEND_DESC" to "Рекомендуем очистить архив матчей, поскольку поменялась система в игре.",
        "MIGRATION_RECOMMEND_OK" to "ОК",
        "STATUS_TITLE_LABEL" to "Статистическое обновление",
        "CHANGELOG_BTN" to "Список изменений",
        "CHANGELOG_TITLE" to "Список изменений",
        "CHANGELOG_TEXT" to "Версия 0.4-pre1 (Статистическое обновление)\n\n• Новый обзор: доля побед, победы, поражения, ничьи и серии побед.\n\n• График динамики, фильтры по периоду, типу игры и правилам.\n\n• Новый архив, поиск соперников, подробности партий и поиск в логах.\n\n• Новые партии сохраняют длительность, правила, число игроков и размер колоды. Старая история сохранена; неизвестные данные не выдумываются.\n\n• Первый предрелиз: настольные порты и расширенный разбор партий ещё в разработке.",
        "BOT_DECENT_TITLE" to "ЛЮБИТЕЛЬСКИЙ БОТ",
        "BOT_DECENT_DESC" to "Разыгрывает простые допустимые комбинации. Отлично подходит для начинающих, желающих освоить базовый порядок карт в дураке.",
        "BOT_AI_TITLE" to "АНАЛИТИЧЕСКИЙ ИИ-БОТ",
        "BOT_AI_DESC" to "Защищается с холодным расчетом. Отслеживает все сыгранные карты, бережет козыри для решающих моментов в конце игры и отдает приоритет стратегическому сбросу.",
        "SETTINGS" to "Настройки",
        "SOUND_TAB" to "Звук",
        "LANG_TAB" to "Язык",
        "MUSIC_VOL" to "Музыка",
        "SFX_VOL" to "Эффекты"
    )

    private val itTranslations = mapOf(
        "APP_TITLE" to "Durak Offline",
        "PLAY_OFFLINE" to "Gioca Offline",
        "PLAY_ONLINE" to "Multiplayer Locale",
        "BOT_SETUP_TITLE" to "Partita Offline",
        "DIFFICULTY" to "Difficoltà Bot",
        "EASY" to "Facile (Casuale)",
        "HARD" to "Difficile (Analitico)",
        "START_GAME" to "Inizia Gioco",
        "P2P_TITLE" to "Online Locale",
        "NSD_STATUS" to "Rilevamento Wi-Fi Hub",
        "HOST_LOBBY" to "Crea una Stanza",
        "MY_IP" to "Tuo IP Host:",
        "DISCOVERY_ACTIVE" to "Ricerca host locais in corso...",
        "TAP_TO_CONNECT" to "Tocca per connetterti",
        "MANUAL_CONNECT" to "Connessione IP Diretta",
        "ENTER_HOST_IP" to "Inserisci l'indirizzo IP dell'host",
        "CONNECT_BTN" to "Connetti",
        "WAITING_LOBBY" to "Stanza aperta. In attesa del giocatore...",
        "DISCONNECTED" to "Disconnesso",
        "CONNECTING" to "Connessione in corso...",
        "BACK" to "Indietro",
        "TAKE" to "Prendi Tutto",
        "BITO" to "Bito / Passa",
        "RESTART" to "Gioca Ancora",
        "MENU" to "Menu Principale",
        "DECK" to "Mazzo",
        "TRUMP" to "Trionfo",
        "STATS_TITLE" to "Statistiche",
        "CLEAR_STATS" to "Cancella Archivi",
        "EMPTY_STATS" to "Nessuna cronologia registrata.",
        "GAME_LOGS" to "Registro di Battaglia",
        "TURN_PLAYER" to "Tuo Turno",
        "TURN_BOT" to "Il Bot sta pensando...",
        "TURN_OPPONENT" to "Turno dell'Avversario",
        "WIN_TITLE" to "VITTORIA!",
        "LOST_TITLE" to "SCONFITTA! SEI IL DURAK!",
        "DRAW_TITLE" to "PAREGGIO!",
        "DISC_TITLE" to "Avversario disconnesso!",
        "EXIT_CONFIRM_TITLE" to "Esci dal match?",
        "EXIT_CONFIRM_DESC" to "Uscire dal match equivale a una sconfitta. Sei sicuro di voler uscire?",
        "EXIT_CONFIRM_YES" to "Esci",
        "EXIT_CONFIRM_NO" to "Rimani",
        "CLEAR_CONFIRM_TITLE" to "Svuotare l'archivio?",
        "CLEAR_CONFIRM_DESC" to "Sei sicuro di voler svuotare l'archivio delle partite?",
        "CLEAR_CONFIRM_YES" to "Svuota",
        "CLEAR_CONFIRM_NO" to "Annulla",
        "MIGRATION_RECOMMEND_TITLE" to "Raccomandazione",
        "MIGRATION_RECOMMEND_DESC" to "Consigliamo di svuotare l'archivio delle partite, poiché il sistema di gioco è cambiato.",
        "MIGRATION_RECOMMEND_OK" to "OK",
        "STATUS_TITLE_LABEL" to "Aggiornamento delle statistiche",
        "CHANGELOG_BTN" to "Registro",
        "CHANGELOG_TITLE" to "Registro Modifiche",
        "CHANGELOG_TEXT" to "Versione 0.4-pre1 (Aggiornamento delle statistiche)\n\n• Nuova panoramica: percentuale di vittorie, risultati e serie di vittorie.\n\n• Grafico dei progressi e filtri per periodo, tipo di gioco e regole.\n\n• Nuovo archivio, ricerca avversari, dettagli delle partite e ricerca nei registri.\n\n• Le nuove partite registrano durata, regole, giocatori e mazzo. La cronologia esistente è conservata, senza inventare dati mancanti.\n\n• Prima anteprima: versioni desktop e analisi avanzata sono ancora in sviluppo.",
        "BOT_DECENT_TITLE" to "BOT AMATORIALE",
        "BOT_DECENT_DESC" to "Gioca combinazioni semplici e valide. Ottimo per i principianti che vogliono imparare la sequenza base delle carte del durak.",
        "BOT_AI_TITLE" to "BOT ANALITICO IA",
        "BOT_AI_DESC" to "Difende con freddo calcolo. Tiene traccia di tutte le carte giocate, conserva i trionfi per le fasi finali e dà priorità a scarti strategici.",
        "SETTINGS" to "Impostazioni",
        "SOUND_TAB" to "Audio",
        "LANG_TAB" to "Lingua",
        "MUSIC_VOL" to "Musica",
        "SFX_VOL" to "Effetti"
    )

    private val uaTranslations = mapOf(
        "APP_TITLE" to "Дурник Офлайн",
        "PLAY_OFFLINE" to "Грати Офлайн",
        "PLAY_ONLINE" to "Мультиплеєр (Wi-Fi)",
        "BOT_SETUP_TITLE" to "Офлайн Налаштування",
        "DIFFICULTY" to "Складність Бота",
        "EASY" to "Легкий (Випадковий)",
        "HARD" to "Важкий (Аналітичний)",
        "START_GAME" to "Почати Гру",
        "P2P_TITLE" to "Локальний Онлайн",
        "NSD_STATUS" to "Пошук Локальних Хостів",
        "HOST_LOBBY" to "Створити Кімнату",
        "MY_IP" to "Ваш IP Хоста:",
        "DISCOVERY_ACTIVE" to "Пошук локальних хостів...",
        "TAP_TO_CONNECT" to "Натисніть для підключення",
        "MANUAL_CONNECT" to "Пряме IP-Підключення",
        "ENTER_HOST_IP" to "Введіть IP-адресу хоста",
        "CONNECT_BTN" to "Підключитися",
        "WAITING_LOBBY" to "Кімнату відкрито. Очікування гравця...",
        "DISCONNECTED" to "Відключено",
        "CONNECTING" to "Підключення...",
        "BACK" to "Назад",
        "TAKE" to "Взяти Все",
        "BITO" to "Бито / Пас",
        "RESTART" to "Грати Знову",
        "MENU" to "Головне Меню",
        "DECK" to "Колода",
        "TRUMP" to "Козир",
        "STATS_TITLE" to "Статистика",
        "CLEAR_STATS" to "Очистити Списки",
        "EMPTY_STATS" to "Історія матчів відсутня.",
        "GAME_LOGS" to "Лог Битви",
        "TURN_PLAYER" to "Ваш Хід",
        "TURN_BOT" to "Бот думает...",
        "TURN_OPPONENT" to "Хід Опонента",
        "WIN_TITLE" to "ПЕРЕМОГА!",
        "LOST_TITLE" to "ПОРАЗКА! ВИ ДУРНИК!",
        "DRAW_TITLE" to "НІЧИЯ!",
        "DISC_TITLE" to "Гравець відключився!",
        "EXIT_CONFIRM_TITLE" to "Вийти з гри?",
        "EXIT_CONFIRM_DESC" to "Вихід із партії рівносильний поразці. Ви точно хочете вийти?",
        "EXIT_CONFIRM_YES" to "Вийти",
        "EXIT_CONFIRM_NO" to "Залишитися",
        "CLEAR_CONFIRM_TITLE" to "Очистити архів?",
        "CLEAR_CONFIRM_DESC" to "Ви точно хочете очистити архів битв?",
        "CLEAR_CONFIRM_YES" to "Очистити",
        "CLEAR_CONFIRM_NO" to "Скасувати",
        "MIGRATION_RECOMMEND_TITLE" to "Рекомендація",
        "MIGRATION_RECOMMEND_DESC" to "Рекомендуємо очистити архів матчів, оскільки змінилася система у грі.",
        "MIGRATION_RECOMMEND_OK" to "ОК",
        "STATUS_TITLE_LABEL" to "Статистичне оновлення",
        "CHANGELOG_BTN" to "Список змін",
        "CHANGELOG_TITLE" to "Список змін",
        "CHANGELOG_TEXT" to "Версія 0.4-pre1 (Статистичне оновлення)\n\n• Новий огляд: частка перемог, результати й серії перемог.\n\n• Графік динаміки, фільтри за періодом, типом гри та правилами.\n\n• Новий архів, пошук суперників, подробиці партій і пошук у логах.\n\n• Нові партії зберігають тривалість, правила, кількість гравців і розмір колоди. Стару історію збережено, невідомі дані не вигадуються.\n\n• Перший передреліз: настільні порти й розширений розбір ігор ще розробляються.",
        "SETTINGS" to "Налаштування",
        "SOUND_TAB" to "Звук",
        "LANG_TAB" to "Мова",
        "MUSIC_VOL" to "Музика",
        "SFX_VOL" to "Ефекти"
    )

    fun getString(key: String): String {
        return when (_appLanguage.value) {
            AppLanguage.RU -> ruTranslations[key] ?: key
            AppLanguage.IT -> itTranslations[key] ?: enTranslations[key] ?: key
            AppLanguage.UA -> uaTranslations[key] ?: ruTranslations[key] ?: key
            else -> enTranslations[key] ?: key
        }
    }

    // Settings actions
    fun setLanguage(lang: AppLanguage) {
        _appLanguage.value = lang
        prefs.edit().putString("lang", lang.name).apply()
    }

    fun toggleLanguage() {
        val next = when (_appLanguage.value) {
            AppLanguage.EN -> AppLanguage.RU
            AppLanguage.RU -> AppLanguage.IT
            AppLanguage.IT -> AppLanguage.UA
            AppLanguage.UA -> AppLanguage.EN
        }
        _appLanguage.value = next
        prefs.edit().putString("lang", next.name).apply()
    }

    fun setDifficulty(hard: Boolean) {
        _isBotHard.value = hard
    }

    fun navigateTo(screen: Screen) {
        if (screen == Screen.CUSTOM_DECK) customDeckReturnScreen = _currentScreen.value
        // Handle closing networking resources if leaving multiplayer hubs
        if (screen != Screen.GAME_TABLE && screen != Screen.MULTIPLAYER_HUB && screen != Screen.CUSTOM_DECK) {
            multiplayerManager.leaveRoom()
            MultiplayerSessionService.stop(getApplication())
            multiplayerGameActive = false
        }
        _currentScreen.value = screen
    }

    fun forfeitMatch() {
        val currentScreen = _currentScreen.value
        if (currentScreen != Screen.GAME_TABLE) {
            navigateTo(Screen.MAIN_MENU)
            return
        }

        val snapshot = _gameState.value
        if (snapshot.matchStatus == MatchStatus.PLAYING) {
            recordedEndReason = "FORFEIT"
            if (_activeMode.value != GameMode.OFFLINE && multiplayerGameActive) {
                val finalSnapshot = snapshot.copy(matchStatus = MatchStatus.LOST)
                _gameState.value = finalSnapshot
                checkAndPersistRoomResult(finalSnapshot)
                navigateTo(Screen.MAIN_MENU)
                return
            }
            // Forfeit is equivalent to defeat
            engine.matchStatus = MatchStatus.LOST
            engine.log("Player surrendered and left the match.", "Игрок сдался и вышел из партии.")
            val finalSnapshot = engine.createSnapshot().copy(matchStatus = MatchStatus.LOST, opponentName = snapshot.opponentName)
            _gameState.value = finalSnapshot
            
            checkAndPersistRoomResult(finalSnapshot)
        }
        navigateTo(Screen.MAIN_MENU)
    }

    // --- GAME CONTROL ACTIONS ---

    // Starts offline bot match
    fun startOfflineMatch() {
        _activeMode.value = GameMode.OFFLINE
        hasPersistedThisGame = false
        val transferEnabled = (_offlineSubMode.value == OfflineSubMode.TRANSFER)
        val selectedOption = _offlineDeckOption.value
        val deckSize = if (selectedOption == OfflineDeckOption.DECK_52) 52 else 36
        val customDeck = if (selectedOption == OfflineDeckOption.CUSTOM) _customDeckIds.value else null
        
        val pName = if (_playerNickname.value.isBlank()) "Player" else _playerNickname.value
        beginStatistics(transferEnabled, 2, customDeck?.size ?: deckSize)
        engine.startMatch(
            player1Name = pName,
            player2Name = if (_isBotHard.value) "AI Bot" else "Bot",
            isBotGame = true,
            deckSize = deckSize,
            isTransferMode = transferEnabled,
            customDeckIds = customDeck
        )
        _gameState.value = engine.createSnapshot().copy(opponentName = if (_isBotHard.value) "AI Bot" else "Bot")
        com.example.audio.DurakAudioManager.playSFX(1)
        _currentScreen.value = Screen.GAME_TABLE
        triggerBotRoutineIfNeeded() // Fixes bot not making first move if bot goes first!
    }

    // Starts multiplayer matchmaking: Creates a Host room
    fun startHostingLobby() {
        MultiplayerSessionService.start(getApplication())
        _activeMode.value = GameMode.ONLINE_HOST
        hasPersistedThisGame = false
        _opponentNickname.value = "Guest"
        val pName = _playerNickname.value.ifBlank { "Player" }
        multiplayerGameActive = false
        multiplayerManager.startHost(
            capacity = _mpLobbyPlayersCount.value,
            hostNickname = pName
        )
        syncHostedSettings()
        _currentScreen.value = Screen.MULTIPLAYER_HUB
    }

    /** Starts a host-authoritative game for every player currently in the room. */
    fun startHostedMatch(): Boolean {
        if (multiplayerGameActive || _lobbySettingsError.value) return false
        val room = multiplayerManager.lobby.value ?: return false
        if (_activeMode.value != GameMode.ONLINE_HOST || !room.canStart) return false
        val pName = _playerNickname.value.ifBlank { "Player" }
        _opponentNickname.value = room.players.firstOrNull { !it.isHost }?.nickname ?: "Guest"
        hasPersistedThisGame = false
        val deckSize = room.settings.deckSize
        val customDeck = room.settings.customDeckIds
        if (customDeck != null && customDeck.size < room.players.size * 6) return false
        val started = runCatching {
            multiplayerEngine.start(
                players = room.players.map { MultiplayerDurakEngine.Seat(it.id, if (it.isHost) pName else it.nickname) },
                deckSize = deckSize,
                transferMode = room.settings.transfer,
                customDeckIds = customDeck
            )
        }.isSuccess
        if (!started) return false
        if (!multiplayerManager.lockLobbyForMatch(room.players.map { it.id }.toSet())) return false
        beginStatistics(room.settings.transfer, room.players.size, room.settings.customDeckIds?.size ?: room.settings.deckSize)
        recordedMatchKey = multiplayerEngine.snapshotFor("host").matchId
        multiplayerGameActive = true
        com.example.audio.DurakAudioManager.playSFX(1)
        pushMultiplayerState()
        _currentScreen.value = Screen.GAME_TABLE
        return true
    }

    // Starts client discovery and searches hosts
    fun startSearchingHosts() {
        _activeMode.value = GameMode.ONLINE_CLIENT
        _opponentNickname.value = "Host"
        multiplayerManager.startHostDiscovery()
        _currentScreen.value = Screen.MULTIPLAYER_HUB
    }

    fun connectToIpAddress(ip: String) {
        restoredStatisticsSession = false
        MultiplayerSessionService.start(getApplication())
        _activeMode.value = GameMode.ONLINE_CLIENT
        val entered = ip.trim()
        val discoveredByCode = multiplayerManager.discoveredHosts.value.firstOrNull { service ->
            service.serviceName.removePrefix("Durak-").equals(entered, ignoreCase = true)
        }
        multiplayerGameActive = false
        hasPersistedThisGame = false
        multiplayerManager.connectToHost(
            discoveredByCode?.host?.hostAddress ?: entered,
            nickname = _playerNickname.value.ifBlank { "Player" }
        )
    }

    fun sendLobbyChat(text: String) = multiplayerManager.sendLobbyChat(text)

    // --- PLAYER ACTION ROUTERS ---

    // Handles physical card play action
    fun playCard(card: Card, forceDefenseOnly: Boolean = false, intentTransferOnly: Boolean = false, targetAttackCard: Card? = null) {
        val snapshot = _gameState.value
        if (snapshot.matchStatus != MatchStatus.PLAYING || roomIsPaused()) return

        if (_activeMode.value == GameMode.OFFLINE) {
            // Check if user is Attacking
            val isUserAttacking = (engine.attackerId == "player")
            if (isUserAttacking) {
                if (!intentTransferOnly) {
                    if (engine.performAttack("player", card)) {
                        com.example.audio.DurakAudioManager.playSFX(2)
                        refreshLocalState()
                        triggerBotRoutineIfNeeded()
                    }
                }
            } else {
                // User is Defending.
                val canTransfer = engine.isTransferMode && 
                        engine.tablePairs.isNotEmpty() && 
                        engine.tablePairs.all { it.defenseCard == null } &&
                        engine.tablePairs.any { it.attackCard.rank == card.rank }

                if (canTransfer && intentTransferOnly) {
                    if (engine.performTransfer("player", card)) {
                        com.example.audio.DurakAudioManager.playSFX(4)
                        refreshLocalState()
                        triggerBotRoutineIfNeeded()
                    }
                } else if (!intentTransferOnly) {
                    // Highlight or auto-match with the specified/first undefended card on Table
                    val undefendedPair = if (targetAttackCard != null) {
                        engine.tablePairs.find { it.attackCard == targetAttackCard && it.defenseCard == null }
                    } else {
                        engine.tablePairs.find { it.defenseCard == null }
                    }
                    if (undefendedPair != null) {
                        if (engine.performDefense("player", undefendedPair.attackCard, card)) {
                            com.example.audio.DurakAudioManager.playSFX(2)
                            refreshLocalState()
                            triggerBotRoutineIfNeeded()
                        }
                    }
                }
            }
        } else if (_activeMode.value == GameMode.ONLINE_HOST) {
            val changed = when {
                intentTransferOnly -> multiplayerEngine.transfer("host", card)
                snapshot.defenderPlayerId == "host" -> {
                    val target = targetAttackCard ?: snapshot.tablePairs.firstOrNull { it.defenseCard == null }?.attackCard
                    target != null && multiplayerEngine.defend("host", target, card)
                }
                else -> multiplayerEngine.attack("host", card)
            }
            if (changed) {
                com.example.audio.DurakAudioManager.playSFX(if (intentTransferOnly) 4 else 2)
                pushMultiplayerState()
            }
        } else {
            // A client sends only an intent; the host validates it and publishes a fresh private projection.
            val payload = if (intentTransferOnly) {
                MultiplayerGameProtocol.transfer(card)
            } else if (snapshot.defenderPlayerId == snapshot.localPlayerId) {
                val undefendedPair = if (targetAttackCard != null) {
                    snapshot.tablePairs.find { it.attackCard == targetAttackCard && it.defenseCard == null }
                } else {
                    snapshot.tablePairs.find { it.defenseCard == null }
                }
                if (undefendedPair != null) {
                    MultiplayerGameProtocol.defend(undefendedPair.attackCard, card)
                } else null
            } else MultiplayerGameProtocol.attack(card)
            if (payload != null) {
                multiplayerManager.sendMessage(payload)
                if (intentTransferOnly) {
                    com.example.audio.DurakAudioManager.playSFX(4)
                } else {
                    com.example.audio.DurakAudioManager.playSFX(2)
                }
            }
        }
    }

    fun takeBackCard(card: Card) {
        val snapshot = _gameState.value
        if (snapshot.matchStatus != MatchStatus.PLAYING || roomIsPaused()) return

        if (_activeMode.value == GameMode.ONLINE_HOST) {
            if (multiplayerEngine.takeBack("host", card)) pushMultiplayerState()
        } else if (_activeMode.value == GameMode.ONLINE_CLIENT) {
            multiplayerManager.sendMessage(MultiplayerGameProtocol.takeBack(card))
        }
    }

    // Handles user pressing Bito / Done
    fun pressBito() {
        if (roomIsPaused()) return
        val wasTaking = engine.isDefenderTaking
        if (_activeMode.value == GameMode.OFFLINE) {
            if (engine.performBito("player")) {
                if (wasTaking) {
                    com.example.audio.DurakAudioManager.playSFX(7)
                }
                refreshLocalState()
                triggerBotRoutineIfNeeded()
            }
        } else if (_activeMode.value == GameMode.ONLINE_HOST) {
            if (multiplayerEngine.bito("host")) pushMultiplayerState()
        } else {
            multiplayerManager.sendMessage(MultiplayerGameProtocol.bito())
        }
    }

    // Handles defender pressing "Take All"
    fun pressTakeAll() {
        if (roomIsPaused()) return
        if (_activeMode.value == GameMode.OFFLINE) {
            if (engine.performTakeAll("player")) {
                com.example.audio.DurakAudioManager.playSFX(7)
                refreshLocalState()
                triggerBotRoutineIfNeeded()
            }
        } else if (_activeMode.value == GameMode.ONLINE_HOST) {
            if (multiplayerEngine.take("host")) {
                com.example.audio.DurakAudioManager.playSFX(7)
                pushMultiplayerState()
            }
        } else {
            multiplayerManager.sendMessage(MultiplayerGameProtocol.take())
        }
    }

    private fun pushMultiplayerState() {
        val room = multiplayerManager.lobby.value ?: return
        val hostState = MultiplayerGameProtocol.parseState(
            MultiplayerGameProtocol.state(multiplayerEngine.snapshotFor("host"))
        ) ?: return
        applyMultiplayerState(hostState, "host")
        room.players.asSequence().filterNot { it.isHost }.forEach { player ->
            multiplayerManager.sendMessageToPeer(
                player.id,
                MultiplayerGameProtocol.state(multiplayerEngine.snapshotFor(player.id))
            )
        }
    }

    private fun applyMultiplayerState(state: MultiplayerGameProtocol.State, localId: String) {
        val projected = state.toGameSnapshot(localId)
        val paused = roomIsPaused()
        val snapshot = projected.copy(roomPaused = paused,
            isLocalTurn = projected.isLocalTurn && !paused, canBito = projected.canBito && !paused, canTake = projected.canTake && !paused)
        _opponentNickname.value = snapshot.opponentName
        _gameState.value = snapshot
        checkAndPersistRoomResult(snapshot)
    }

    // Triggered in offline mode to sync visual views and evaluate bots
    private fun refreshLocalState() {
        val snapshot = engine.createSnapshot().copy(opponentName = if (_isBotHard.value) "AI Bot" else "Bot")
        _gameState.value = snapshot
        checkAndPersistRoomResult(snapshot)
    }

    private fun checkAndPersistRoomResult(snapshot: GameStateSnapshot) {
        if (snapshot.matchStatus == MatchStatus.WON || snapshot.matchStatus == MatchStatus.LOST || snapshot.matchStatus == MatchStatus.DRAW) {
            if (hasPersistedThisGame) return
            hasPersistedThisGame = true
            
            val duration = matchStartedElapsed?.let { ((android.os.SystemClock.elapsedRealtime() - it) / 1000).coerceAtLeast(1) } ?: 0
            val mode = if (_activeMode.value == GameMode.OFFLINE) "OFFLINE" else "ONLINE"
            val opponents = if (mode == "ONLINE") snapshot.opponents.joinToString(", ") { it.name } else snapshot.opponentName
            val record = GameStat(mode = mode, result = snapshot.matchStatus.name, opponentName = opponents,
                durationSeconds = duration, matchLogEn = snapshot.gameLogEn.joinToString("\n"), matchLogRu = snapshot.gameLogRu.joinToString("\n"),
                ruleSet = recordedRuleSet, playerCount = recordedPlayerCount, deckSize = recordedDeckSize, endReason = recordedEndReason, matchKey = recordedMatchKey)
            // Capture all fields before launching: a new match must not alter this record.
            viewModelScope.launch(Dispatchers.IO) {
                repository.insert(record)
            }
        }
    }

    // Handles bot triggers with a slight tactical thinking visual delay (1200ms)
    private fun triggerBotRoutineIfNeeded() {
        val snapshot = engine.createSnapshot()
        if (snapshot.matchStatus != MatchStatus.PLAYING) return

        val isBotActiveTurn = (engine.attackerId == "opponent" && (engine.tablePairs.isEmpty() || engine.tablePairs.all { it.defenseCard != null } || engine.isDefenderTaking)) ||
                              (engine.attackerId == "player" && engine.tablePairs.any { it.defenseCard == null } && !engine.isDefenderTaking)
        if (isBotActiveTurn && !_botThinking.value) {
            _botThinking.value = true
            viewModelScope.launch {
                delay(1200) // Thinking aesthetic lapse
                val prevAttacker = engine.attackerId
                val isTransferPossible = engine.isTransferMode && engine.tablePairs.isNotEmpty() && engine.tablePairs.all { it.defenseCard == null }
                val wasTakingBefore = engine.isDefenderTaking
                val BotSuccess = engine.makeBotMove(_isBotHard.value)
                _botThinking.value = false
                val isTakingNow = engine.isDefenderTaking
                refreshLocalState()
                if (BotSuccess) {
                    if (isTakingNow && !wasTakingBefore) {
                        com.example.audio.DurakAudioManager.playSFX(7) // Bot declared take
                    } else if (!isTakingNow && wasTakingBefore) {
                        com.example.audio.DurakAudioManager.playSFX(7) // Bot completed take
                    } else if (isTransferPossible && engine.attackerId != prevAttacker) {
                        com.example.audio.DurakAudioManager.playSFX(4) // Bot transferred cards
                    } else if (engine.tablePairs.isEmpty() && prevAttacker != engine.attackerId) {
                        // Bito happened, no card was thrown by bot on table in this sub-step
                    } else {
                        com.example.audio.DurakAudioManager.playSFX(3) // Bot threw/beat card
                    }
                    // Loop bot moves (e.g., if bot defended, it might also attack next right away)
                    triggerBotRoutineIfNeeded()
                }
            }
        }
    }

    // Host actions are evaluated serially on the main dispatcher. Socket streams
    // have one FIFO writer each, so clients see the same accepted move order.
    private fun handleNetworkMessage(msg: String, senderId: String? = null) {
        if (msg == "MULTI_RETURN_LOBBY" && _activeMode.value == GameMode.ONLINE_CLIENT) {
            multiplayerGameActive = false
            restoredStatisticsSession = false
            _currentScreen.value = Screen.MULTIPLAYER_HUB
            return
        }
        if (msg == "MULTI_DISCONNECT" || msg == "MULTI_RESUMED") {
            if (multiplayerGameActive && _activeMode.value == GameMode.ONLINE_HOST) pushMultiplayerState()
            return
        }
        if (msg == "MULTI_LEAVE" && _activeMode.value == GameMode.ONLINE_HOST) {
            val id = senderId ?: return
            if (multiplayerGameActive) multiplayerEngine.forfeit(id)
            multiplayerManager.removePeer(id)
            if (multiplayerGameActive) pushMultiplayerState()
            return
        }
        if (msg == "MULTI_ABORT" || msg.startsWith("SESSION_REJECT:")) {
            multiplayerGameActive = false
            _gameState.value = _gameState.value.copy(matchStatus = MatchStatus.PLAYER_DISCONNECTED)
            multiplayerManager.forgetSession()
            multiplayerManager.stopAll()
            MultiplayerSessionService.stop(getApplication())
            return
        }
        if (_activeMode.value == GameMode.ONLINE_CLIENT) {
            val state = MultiplayerGameProtocol.parseState(msg) ?: return
            val localId = multiplayerManager.localPlayerId.value ?: return
            if (state.players.none { it.id == localId }) return
            val oldState = _gameState.value
            if (!multiplayerGameActive || (state.matchId.isNotBlank() && state.matchId != recordedMatchKey)) {
                val settings = multiplayerLobby.value?.settings
                beginStatistics(state.transferMode, state.players.size, settings?.customDeckIds?.size ?: settings?.deckSize ?: 0)
                recordedMatchKey = state.matchId.takeIf { it.isNotBlank() }
                // A nonempty table is already in progress; don't fabricate full duration.
                if (restoredStatisticsSession || state.table.isNotEmpty() || state.discardSize > 0 || state.players.any { it.handSize != 6 }) matchStartedElapsed = null
            }
            multiplayerGameActive = true
            applyMultiplayerState(state, localId)
            if (_currentScreen.value != Screen.GAME_TABLE) {
                com.example.audio.DurakAudioManager.playSFX(1)
                _currentScreen.value = Screen.GAME_TABLE
            } else if (oldState.tablePairs != state.table) {
                com.example.audio.DurakAudioManager.playSFX(3)
            }
            return
        }
        if (_activeMode.value != GameMode.ONLINE_HOST || !multiplayerGameActive || roomIsPaused()) return
        val playerId = senderId ?: return
        val changed = when (val action = MultiplayerGameProtocol.parseAction(msg)) {
            is MultiplayerGameProtocol.Action.Attack -> multiplayerEngine.attack(playerId, action.card)
            is MultiplayerGameProtocol.Action.Defend -> multiplayerEngine.defend(playerId, action.attack, action.defense)
            is MultiplayerGameProtocol.Action.Transfer -> multiplayerEngine.transfer(playerId, action.card)
            is MultiplayerGameProtocol.Action.TakeBack -> multiplayerEngine.takeBack(playerId, action.card)
            MultiplayerGameProtocol.Action.Take -> multiplayerEngine.take(playerId)
            MultiplayerGameProtocol.Action.Bito -> multiplayerEngine.bito(playerId)
            null -> false
        }
        if (changed) pushMultiplayerState()
    }

    // Stats functions
    fun clearMatchHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearAll()
        }
    }

    override fun onCleared() {
        super.onCleared()
        multiplayerManager.shutdown()
        MultiplayerSessionService.stop(getApplication())
    }
}
