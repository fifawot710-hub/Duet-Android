package app.duet.mobile.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import kotlin.random.Random
import kotlinx.coroutines.delay
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import app.duet.mobile.core.CollectionDetail
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveMode
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.playback.Samples
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.playback.startPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.duet.mobile.queue.streamSource
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.NotificationTapAction
import app.duet.mobile.sources.Sources
import app.duet.mobile.sync.Collections
import app.duet.mobile.ui.collection.DetailScreen
import app.duet.mobile.ui.collection.PlaylistsView
import app.duet.mobile.ui.library.Catalogue
import app.duet.mobile.ui.player.FullPlayer
import app.duet.mobile.ui.player.MiniPlayer
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.buildCoverLookup
import app.duet.mobile.ui.player.rememberPlayerUiState
import app.duet.mobile.ui.player.skipToNext
import app.duet.mobile.ui.player.togglePlayPause
import app.duet.mobile.ui.search.SearchScreen
import app.duet.mobile.ui.services.SignInPage
import app.duet.mobile.ui.settings.SettingsScreen
import app.duet.mobile.ui.settings.SettingsSection
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.wave.WaveScreen

private const val TAB_WAVE = 0
private const val TAB_FAVORITES = 1
private const val TAB_SEARCH = 2
private const val TAB_SETTINGS = 3
private const val BACK_EXIT_WINDOW_MS = 2_000L

internal fun shouldExitOnBack(
    lastBackMs: Long,
    nowMs: Long,
    windowMs: Long = BACK_EXIT_WINDOW_MS
): Boolean = lastBackMs > 0L && (nowMs - lastBackMs) in 0L..windowMs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Duet(
    model: Collections,
    player: MediaController?,
    connectionError: Boolean,
    sessionExtras: Bundle = Bundle.EMPTY,
    openPlayerSignal: Int = 0
) {
    val library by model.library.collectAsStateWithLifecycle()
    val playlistsState by model.playlists.collectAsStateWithLifecycle()
    val searchState by model.search.collectAsStateWithLifecycle()
    val waveTuningState by model.waveTuning.collectAsStateWithLifecycle()
    val likeBusy by model.likeBusy.collectAsStateWithLifecycle()
    val appSettings by AppSettingsStore.state.collectAsStateWithLifecycle()
    val settingsLoaded by AppSettingsStore.loaded.collectAsStateWithLifecycle()
    val connections by Sources.connections.collectAsStateWithLifecycle()
    val signing by Sources.signing.collectAsStateWithLifecycle()
    val connected = connections.filter { it.connected }.map { it.service }.toSet()

    // Cold launch respects the user's configured start tab (default "Избранное", index 1).
    var tab by rememberSaveable { mutableIntStateOf(appSettings.startTab.index) }
    var startTabApplied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settingsLoaded) {
        if (settingsLoaded && !startTabApplied) {
            tab = appSettings.startTab.index
            startTabApplied = true
        }
    }
    val activeTab = tab.coerceIn(TAB_WAVE, TAB_SETTINGS)
    var favoritesSection by rememberSaveable { mutableIntStateOf(0) } // 0 = Треки, 1 = Плейлисты
    var playlistFilter by rememberSaveable { mutableStateOf<Source?>(null) }
    var settingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    var detail by remember { mutableStateOf<CollectionDetail?>(null) }
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingOpenPlayer by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<Source?>(null) }
    val list = rememberLazyListState()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val uiScope = rememberCoroutineScope()
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        AppSettingsStore.markNotificationPermissionAsked()
    }

    val coverLookup = remember(library?.tracks) { buildCoverLookup(library?.tracks.orEmpty()) }
    val playerState = rememberPlayerUiState(player, sessionExtras, coverLookup)

    // Android 13+: ask for POST_NOTIFICATIONS once when playback queue appears so media controls show in shade.
    LaunchedEffect(settingsLoaded, appSettings.notificationPermissionAsked, playerState.hasQueue) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            settingsLoaded &&
            !appSettings.notificationPermissionAsked &&
            playerState.hasQueue
        ) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                AppSettingsStore.markNotificationPermissionAsked()
            } else {
                AppSettingsStore.markNotificationPermissionAsked()
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun openAccounts() {
        detail = null
        startTabApplied = true
        tab = TAB_SETTINGS
        settingsSection = SettingsSection.ACCOUNTS
    }

    LaunchedEffect(playerState.hasQueue) {
        if (!playerState.hasQueue) playerExpanded = false
    }
    LaunchedEffect(openPlayerSignal) {
        if (openPlayerSignal > 0 && appSettings.notificationTapAction == NotificationTapAction.FULL_PLAYER) {
            pendingOpenPlayer = true
        }
    }
    LaunchedEffect(pendingOpenPlayer, playerState.hasQueue) {
        if (pendingOpenPlayer && playerState.hasQueue) {
            playerExpanded = true
            pendingOpenPlayer = false
        }
    }

    val isLiked: (Track) -> Boolean = { track -> library?.isLiked(track) == true }

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun startQueue(items: List<MediaItem>, start: Int) {
        if (player?.isConnected != true || items.isEmpty()) return
        player.sendCustomCommand(PlaybackCommands.STOP_WAVE, Bundle.EMPTY)
        player.sendCustomCommand(PlaybackCommands.RESET_SHUFFLE, Bundle.EMPTY)
        player.startPlaylist(items, start.coerceIn(0, items.lastIndex))
    }

    fun playSamples() {
        if (player?.isConnected != true) {
            toast("Плеер ещё подключается…")
            return
        }
        uiScope.launch {
            val items = withContext(Dispatchers.IO) { Samples.queue(context) }
            startQueue(items, 0)
            toast("Запущена проба звука (4 × 12 с)")
        }
    }

    fun startTracks(tracks: List<Track>, start: Int, shuffled: Boolean = false) {
        val playable = tracks.filter { it.available && it.source in connected }
        if (playable.isEmpty()) return
        val idx = if (shuffled) Random.nextInt(playable.size) else start.coerceIn(0, playable.lastIndex)
        startQueue(playable.map { it.streamSource().asMediaItem() }, idx)
        if (shuffled && playable.size > 1 && player?.isConnected == true) {
            player.sendCustomCommand(PlaybackCommands.TOGGLE_SHUFFLE, Bundle.EMPTY)
        }
    }

    fun enqueueNext(track: Track) {
        if (player?.isConnected != true || !track.available || track.source !in connected) return
        val item = track.streamSource().asMediaItem()
        if (player.mediaItemCount == 0) {
            startQueue(listOf(item), 0)
        } else {
            val insertAt = (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
            player.addMediaItem(insertAt, item)
            toast("Следующим: ${track.title}")
        }
    }

    fun enqueueEnd(track: Track) {
        if (player?.isConnected != true || !track.available || track.source !in connected) return
        val item = track.streamSource().asMediaItem()
        if (player.mediaItemCount == 0) {
            startQueue(listOf(item), 0)
        } else {
            player.addMediaItem(item)
            toast("В конец очереди: ${track.title}")
        }
    }

    fun handleToggleLike(track: Track) {
        model.toggleLike(track, inWave = playerState.waveActive) { outcome ->
            outcome.onSuccess { nowLiked ->
                toast(if (nowLiked) "Добавлено в избранное" else "Убрано из избранного")
            }.onFailure { err ->
                toast(err.message ?: "Не удалось обновить избранное")
            }
        }
    }

    fun handleDislike(track: Track) {
        model.dislikeTrack(track, inWave = playerState.waveActive) { outcome ->
            outcome.onSuccess {
                toast(if (track.source == Source.YANDEX) "Не нравится · пропускаем" else "Скрыто из волны и избранного")
            }.onFailure { err ->
                toast(err.message ?: "Не удалось отметить трек")
            }
        }
        if (player?.isConnected == true) {
            val currentTrack = playerState.currentAsTrack()
            if (currentTrack != null && currentTrack.key == track.key) {
                if (playerState.canNext) skipToNext(player) else player.pause()
            }
        }
    }

    fun startWave(mode: WaveMode) {
        if (player?.isConnected != true) {
            toast("Плеер ещё подключается…")
            return
        }
        player.sendCustomCommand(PlaybackCommands.START_WAVE, PlaybackCommands.waveBundle(mode.name))
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = sky,
            surface = paper,
            background = paper,
            onSurface = Color(0xFFF6F4FC),
            surfaceVariant = panel
        )
    ) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                val pending = signing
                val activeDetail = detail
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    if (pending != null) {
                        SignInPage(pending) { Sources.signing.value = null }
                    } else {
                        BackHandler(enabled = !playerExpanded && activeDetail == null) {
                            val rootTab = appSettings.startTab.index.coerceIn(TAB_WAVE, TAB_SEARCH)
                            when {
                                activeTab == TAB_SETTINGS && settingsSection != null -> settingsSection = null
                                activeTab != rootTab -> tab = rootTab
                                activeTab == TAB_FAVORITES && favoritesSection != 0 -> favoritesSection = 0
                                activeTab == TAB_FAVORITES && query.isNotEmpty() -> query = ""
                                activeTab == TAB_FAVORITES && filter != null -> filter = null
                                else -> {
                                    val now = SystemClock.elapsedRealtime()
                                    if (shouldExitOnBack(lastBackPressMs, now)) {
                                        activity?.finish()
                                    } else {
                                        lastBackPressMs = now
                                        toast("Нажмите ещё раз для выхода")
                                    }
                                }
                            }
                        }
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(start = 18.dp, end = 18.dp, top = 8.dp)
                        ) {
                            if (activeDetail != null) {
                                DetailScreen(
                                    detail = activeDetail,
                                    activeMediaId = playerState.currentMediaId,
                                    isPlaying = playerState.playing,
                                    onTogglePlayPause = { togglePlayPause(player) },
                                    isLiked = isLiked,
                                    likeBusy = likeBusy,
                                    onBack = { detail = null },
                                    onPlayTracks = { tracks, idx, shuffled -> startTracks(tracks, idx, shuffled) },
                                    onPlayNext = ::enqueueNext,
                                    onAddToEnd = ::enqueueEnd,
                                    onToggleLike = ::handleToggleLike
                                )
                            } else {
                                if (connectionError) {
                                    Text(
                                        "Не удалось подключить плеер",
                                        color = gold,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                                when (activeTab) {
                                    TAB_WAVE -> WaveScreen(
                                        playerState = playerState,
                                        player = player,
                                        connected = connected,
                                        tuningState = waveTuningState,
                                        isLiked = isLiked,
                                        likeBusy = likeBusy,
                                        onStartWave = ::startWave,
                                        onLoadTuning = { model.loadWaveTuning(force = true) },
                                        onSelectTuning = { key, value ->
                                            model.updateWaveTuning(key, value) {
                                                player?.sendCustomCommand(PlaybackCommands.WAVE_TUNING_CHANGED, Bundle.EMPTY)
                                            }
                                        },
                                        onToggleLike = ::handleToggleLike,
                                        onDislike = ::handleDislike,
                                        onOpenAccounts = ::openAccounts
                                    )

                                    TAB_FAVORITES -> {
                                        val isSectionSyncing = if (favoritesSection == 0) {
                                            library?.syncing == true
                                        } else {
                                            playlistsState.loading
                                        }
                                        var pullRefreshActive by remember(favoritesSection) { mutableStateOf(false) }
                                        LaunchedEffect(pullRefreshActive, isSectionSyncing) {
                                            if (!pullRefreshActive) return@LaunchedEffect
                                            if (!isSectionSyncing) {
                                                delay(350)
                                                pullRefreshActive = false
                                            }
                                        }
                                        val pullState = rememberPullToRefreshState()
                                        PullToRefreshBox(
                                            isRefreshing = pullRefreshActive,
                                            onRefresh = {
                                                if (connected.isNotEmpty()) {
                                                    pullRefreshActive = true
                                                    if (favoritesSection == 0) model.refreshAll()
                                                    else model.loadPlaylists(force = true)
                                                }
                                            },
                                            state = pullState,
                                            indicator = {
                                                PullToRefreshDefaults.Indicator(
                                                    state = pullState,
                                                    isRefreshing = pullRefreshActive,
                                                    containerColor = panel,
                                                    color = sky,
                                                    modifier = Modifier.align(Alignment.TopCenter)
                                                )
                                            },
                                            modifier = Modifier.weight(1f).fillMaxWidth()
                                        ) {
                                            Column(Modifier.fillMaxSize()) {
                                                Row(
                                                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    val tracksCount = library?.tracks?.size ?: 0
                                                    val playlistsCount = playlistsState.items.size
                                                    listOf("Треки", "Плейлисты").forEachIndexed { idx, label ->
                                                        val selected = favoritesSection == idx
                                                        val count = if (idx == 0) tracksCount else playlistsCount
                                                        FilterChip(
                                                            selected = selected,
                                                            onClick = { favoritesSection = idx },
                                                            label = {
                                                                val suffix = if (count > 0) "  $count" else ""
                                                                Text(label + suffix, color = if (selected) paper else sky)
                                                            },
                                                            shape = CircleShape,
                                                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                                                        )
                                                    }
                                                    Spacer(Modifier.weight(1f))
                                                    if (connected.isNotEmpty()) {
                                                        IconButton(
                                                            onClick = {
                                                                if (favoritesSection == 0) model.refreshAll()
                                                                else model.loadPlaylists(force = true)
                                                            },
                                                            enabled = !isSectionSyncing,
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Refresh,
                                                                if (favoritesSection == 0) "Обновить избранное" else "Обновить плейлисты",
                                                                tint = if (isSectionSyncing) sub else sky
                                                            )
                                                        }
                                                    }
                                                }
                                                if (favoritesSection == 0) {
                                                    Catalogue(
                                                        library = library,
                                                        query = query,
                                                        onQuery = { query = it },
                                                        filter = filter,
                                                        onFilter = { filter = it },
                                                        state = list,
                                                        connected = connected,
                                                        activeMediaId = playerState.currentMediaId,
                                                        isPlaying = playerState.playing,
                                                        onTogglePlayPause = { togglePlayPause(player) },
                                                        retry = model::retry,
                                                        acceptMassDrop = model::acceptMassDrop,
                                                        playNext = ::enqueueNext,
                                                        addToEnd = ::enqueueEnd,
                                                        unlike = ::handleToggleLike,
                                                        playShuffled = { tracks -> startTracks(tracks, 0, shuffled = true) },
                                                        onOpenAccounts = ::openAccounts
                                                    ) { items, start ->
                                                        startQueue(items, start)
                                                    }
                                                } else {
                                                    PlaylistsView(
                                                        state = playlistsState,
                                                        filter = playlistFilter,
                                                        onFilter = { playlistFilter = it },
                                                        connected = connected,
                                                        onOpenAccounts = ::openAccounts,
                                                        onOpenPlaylist = { pl -> detail = CollectionDetail.Playlist(pl) }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    TAB_SEARCH -> SearchScreen(
                                        state = searchState,
                                        connected = connected,
                                        activeMediaId = playerState.currentMediaId,
                                        isPlaying = playerState.playing,
                                        onTogglePlayPause = { togglePlayPause(player) },
                                        isLiked = isLiked,
                                        likeBusy = likeBusy,
                                        onQueryChange = model::updateSearchQuery,
                                        onSearch = model::runSearch,
                                        onPlayTracks = { tracks, idx -> startTracks(tracks, idx, shuffled = false) },
                                        onPlayNext = ::enqueueNext,
                                        onAddToEnd = ::enqueueEnd,
                                        onToggleLike = ::handleToggleLike,
                                        onOpenPlaylist = { pl -> detail = CollectionDetail.Playlist(pl) },
                                        onOpenAlbum = { alb -> detail = CollectionDetail.Album(alb) },
                                        onOpenArtist = { art -> detail = CollectionDetail.Artist(art) },
                                        onOpenAccounts = ::openAccounts
                                    )

                                    else -> SettingsScreen(
                                        section = settingsSection,
                                        onSelectSection = { settingsSection = it },
                                        library = library,
                                        playlistsState = playlistsState,
                                        appSettings = appSettings,
                                        connected = connected,
                                        queueTrackCount = playerState.items.size,
                                        retry = model::retry,
                                        acceptMassDrop = model::acceptMassDrop,
                                        refreshService = model::refreshService,
                                        onClearVkDisliked = {
                                            Sources.clearVkDisliked()
                                            toast("Скрытые треки VK возвращены в волну")
                                        },
                                        onClearSearchHistory = {
                                            model.clearSearchHistory()
                                            toast("История поиска очищена")
                                        },
                                        onPlaySamples = ::playSamples,
                                        onShowToast = ::toast
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = playerState.hasQueue,
                            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                        ) {
                            MiniPlayer(
                                state = playerState,
                                player = player,
                                onExpand = { playerExpanded = true }
                            )
                        }

                        val labels = listOf("Волна", "Избранное", "Поиск", "Настройки")
                        val icons = listOf(
                            PlayerIcons.Wave,
                            Icons.Default.Favorite,
                            Icons.Default.Search,
                            Icons.Default.Settings
                        )
                        NavigationBar(containerColor = Color(0xFF171821), windowInsets = WindowInsets(0)) {
                            labels.forEachIndexed { i, name ->
                                NavigationBarItem(
                                    selected = activeTab == i,
                                    onClick = {
                                        startTabApplied = true
                                        detail = null
                                        if (i != TAB_SETTINGS || activeTab == TAB_SETTINGS) {
                                            settingsSection = null
                                        }
                                        tab = i
                                    },
                                    icon = { Icon(icons[i], null) },
                                    label = { Text(name, maxLines = 1) },
                                    colors = NavigationBarItemDefaults.colors(
                                        indicatorColor = sky.copy(alpha = .2f),
                                        selectedIconColor = sky,
                                        unselectedIconColor = sub
                                    )
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = playerExpanded && playerState.hasQueue && pending == null,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    FullPlayer(
                        state = playerState,
                        player = player,
                        connected = connected,
                        isLiked = isLiked,
                        likeBusy = likeBusy,
                        onToggleLike = ::handleToggleLike,
                        onDislike = ::handleDislike,
                        keepScreenOn = appSettings.keepScreenOnInPlayer,
                        onCollapse = { playerExpanded = false }
                    )
                }
            }
        }
    }
}
