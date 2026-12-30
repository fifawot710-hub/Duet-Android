package app.duet.mobile.ui

import app.duet.mobile.appText

import app.duet.mobile.ui.theme.*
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
import app.duet.mobile.core.AlbumItem
import app.duet.mobile.core.CollectionDetail
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveMode
import app.duet.mobile.core.primaryArtistName
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.playback.TrackWaveSource
import app.duet.mobile.playback.Samples
import app.duet.mobile.playback.TrackRescueRegistry
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.playback.launchQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.duet.mobile.queue.isDirectlyPlayable
import app.duet.mobile.queue.streamSource
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.NotificationTapAction
import app.duet.mobile.sources.Sources
import app.duet.mobile.sync.Collections
import app.duet.mobile.ui.collection.DetailScreen
import app.duet.mobile.ui.collection.PlaylistPickerDialog
import app.duet.mobile.ui.collection.PlaylistsView
import app.duet.mobile.ui.collection.trackCountLabel
import app.duet.mobile.ui.library.Catalogue
import app.duet.mobile.ui.library.HistoryView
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
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.DuetResources
import app.duet.mobile.settings.*
import app.duet.mobile.R
import androidx.compose.ui.res.stringResource
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.wave.WaveScreen
import app.duet.mobile.updates.UpdateManager
import app.duet.mobile.updates.UpdateUiState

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
    val duetPlaylists by model.duetPlaylists.collectAsStateWithLifecycle()
    val historyRows by model.history.collectAsStateWithLifecycle()
    val offlineActive by model.offlineActive.collectAsStateWithLifecycle()
    val downloads by DownloadManager.state.collectAsStateWithLifecycle()
    val localState by LocalAudioManager.state.collectAsStateWithLifecycle()
    val netStatus by NetworkMonitor.status.collectAsStateWithLifecycle()
    val searchState by model.search.collectAsStateWithLifecycle()
    val waveTuningState by model.waveTuning.collectAsStateWithLifecycle()
    val likeBusy by model.likeBusy.collectAsStateWithLifecycle()
    val appSettings by AppSettingsStore.state.collectAsStateWithLifecycle()
    val settingsLoaded by AppSettingsStore.loaded.collectAsStateWithLifecycle()
    val updateState by UpdateManager.state.collectAsStateWithLifecycle()
    val connections by Sources.connections.collectAsStateWithLifecycle()
    val signing by Sources.signing.collectAsStateWithLifecycle()
    val connected = connections.filter { it.connected }.map { it.service }.toSet()
    val offlineReadyKeys = downloads.doneTrackKeys

    // Quietly check GitHub Releases once per 24h after startup settles.
    LaunchedEffect(settingsLoaded, appSettings.autoCheckUpdates, offlineActive) {
        if (settingsLoaded && appSettings.autoCheckUpdates && !offlineActive) {
            delay(5_000L)
            UpdateManager.checkIfDue()
        }
    }

    val interfacePrefs by AppSettingsStore.interfaceSettings.collectAsStateWithLifecycle()
    val nav = interfacePrefs.screens
    val startId = nav.start(appSettings.startTab.index)
    // Cold launch respects the user's configured start tab (default "Избранное", index 1).
    var tab by rememberSaveable { mutableIntStateOf(appSettings.startTab.index) }
    var startTabApplied by rememberSaveable { mutableStateOf(false) }
    val activeTab = when(tab) {
        4, 5 -> TAB_FAVORITES
        6 -> TAB_SETTINGS
        else -> tab.coerceIn(TAB_WAVE, TAB_SETTINGS)
    }
    var favoritesSection by rememberSaveable { mutableIntStateOf(0) } // 0 = Треки, 1 = Плейлисты
    var playlistFilter by rememberSaveable { mutableStateOf<Source?>(null) }
    var settingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    fun navigate(id: Int) {
        tab = id
        favoritesSection = when(id) { 4 -> 1; 5 -> 2; else -> 0 }
        settingsSection = if (id == 6) SettingsSection.OFFLINE else null
        startTabApplied = true
    }
    LaunchedEffect(settingsLoaded) {
        if (settingsLoaded && !startTabApplied) navigate(startId)
    }
    var detail by rememberSaveable(stateSaver = detailSaver) { mutableStateOf<CollectionDetail?>(null) }
    var playlistPickerTrack by rememberSaveable(stateSaver = pickerSaver) { mutableStateOf<Track?>(null) }
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingOpenPlayer by rememberSaveable { mutableStateOf(false) }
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

    val tracksForCovers = library?.tracks.orEmpty()
    val coverLookup by produceState<Map<String, String>>(emptyMap(), tracksForCovers) {
        value = withContext(Dispatchers.Default) { buildCoverLookup(tracksForCovers) }
    }
    LaunchedEffect(Unit) {
        AppSettingsStore.storageErrors.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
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

    fun openOfflineSettings() {
        detail = null
        startTabApplied = true
        tab = TAB_SETTINGS
        settingsSection = SettingsSection.OFFLINE
    }

    LaunchedEffect(playerState.hasQueue, player) {
        if (!playerState.hasQueue && player?.isConnected == true) {
            if (playerExpanded) pendingOpenPlayer = true
            playerExpanded = false
        }
    }
    LaunchedEffect(openPlayerSignal) {
        if (openPlayerSignal > 0) {
            AppSettingsStore.loaded.first { it }
            pendingOpenPlayer = AppSettingsStore.state.value.notificationTapAction == NotificationTapAction.FULL_PLAYER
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

    val localIds = remember(localState.tracks) { localState.tracks.mapTo(HashSet()) { it.id } }
    var checkingFile by remember(player) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun startQueue(items: List<MediaItem>, start: Int, shuffled: Boolean = false) {
        checkingFile?.cancel()
        if (items.isEmpty()) return
        // Check the actual first item, including when starting a shuffled library.
        val firstIndex = if (shuffled) items.indices.random() else start
        val selected = items.getOrNull(firstIndex) ?: return
        val id = app.duet.mobile.queue.localId(selected.mediaId)
        if (id == null) {
            player?.launchQueue(items, firstIndex, shuffled)
            return
        }
        checkingFile = uiScope.launch {
            if (withContext(Dispatchers.IO) { LocalAudioManager.canOpen(id) }) {
                player?.launchQueue(items, firstIndex, shuffled)
            } else toast(appText(R.string.msg_file_unavailable_rescan_the_folder_in))
        }
    }

    var searchSelection by remember(activeTab, connected, offlineActive, detail) { mutableStateOf<Track?>(null) }
    LaunchedEffect(searchSelection, activeTab, connected, offlineActive, detail) {
        val selected = searchSelection ?: return@LaunchedEffect
        val tracks = library?.tracks.orEmpty()
        val queue = withContext(Dispatchers.Default) {
            val order = app.duet.mobile.core.favoriteOrder(tracks, null, appSettings.librarySort,
                offlineReadyKeys, appSettings.hideDuplicates, appSettings.duplicatePriority)
            app.duet.mobile.queue.favoritePlayback(order.tracks, selected, connected, offlineReadyKeys,
                offlineActive, allowOutside = true)?.let { plan ->
                plan.items.map { it.asMediaItem() } to plan.start
            }
        }
        if (queue != null) startQueue(queue.first, queue.second)
        else toast(appText(R.string.msg_this_track_is_currently_unavailable))
        searchSelection = null
    }

    fun playSamples() {
        if (player?.isConnected != true) {
            toast(appText(R.string.msg_connecting_to_the_player))
            return
        }
        uiScope.launch {
            val items = withContext(Dispatchers.IO) { Samples.queue(context) }
            startQueue(items, 0)
            toast(appText(R.string.msg_sound_test_started_4_12_s))
        }
    }

    fun canQueueTrack(t: Track): Boolean = when {
        t.source == Source.LOCAL -> t.id in localIds
        offlineActive -> t.key in offlineReadyKeys
        else -> t.isDirectlyPlayable(connected, offlineReadyKeys)
    }

    fun startTracks(tracks: List<Track>, start: Int, shuffled: Boolean = false) {
        val selected = tracks.getOrNull(start) ?: return
        val playable = tracks.filter(::canQueueTrack)
        val index = if (shuffled) 0 else playable.indexOfFirst { it === selected }
        if (index < 0 || playable.isEmpty()) return
        startQueue(playable.map { it.streamSource().asMediaItem() }, index, shuffled)
    }

    fun enqueueNext(track: Track) {
        val canQueue = canQueueTrack(track)
        if (player?.isConnected != true || !canQueue) return
        val item = track.streamSource().asMediaItem()
        if (player.mediaItemCount == 0) {
            startQueue(listOf(item), 0)
        } else {
            val insertAt = (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
            player.addMediaItem(insertAt, item)
            toast(appText(R.string.msg_up_next, track.title))
        }
    }

    fun enqueueEnd(track: Track) {
        val canQueue = canQueueTrack(track)
        if (player?.isConnected != true || !canQueue) return
        val item = track.streamSource().asMediaItem()
        if (player.mediaItemCount == 0) {
            startQueue(listOf(item), 0)
        } else {
            player.addMediaItem(item)
            toast(appText(R.string.msg_added_to_end_of_queue, track.title))
        }
    }

    fun enqueueDownloads(tracks: List<Track>) {
        if (offlineActive) {
            toast(appText(R.string.msg_turn_off_offline_mode_to_download))
            return
        }
        DownloadManager.enqueue(tracks) { added ->
            toast(when (added) {
                null -> appText(R.string.msg_couldn_t_save_the_download_queue)
                0 -> appText(R.string.msg_these_tracks_are_already_downloaded_or)
                1 -> appText(R.string.msg_queued_for_download_music_duet)
                else -> appText(R.string.msg_queued_for_download, trackCountLabel(added))
            })
        }
    }

    val requestRemoval = app.duet.mobile.ui.settings.rememberDownloadRemoval(::toast)
    fun removeDownload(track: Track) = requestRemoval(track.key)

    fun openArtistFromTrack(track: Track) {
        val artist = primaryArtistName(track.artist)
        if (artist.isEmpty()) {
            toast(appText(R.string.msg_no_artist_listed_for_this_track))
            return
        }
        playerExpanded = false
        detail = null
        startTabApplied = true
        if (!offlineActive && connected.isNotEmpty()) {
            tab = TAB_SEARCH
            model.runSearch(artist)
        } else {
            tab = TAB_FAVORITES
            favoritesSection = 0
            filter = null
            query = artist
        }
    }

    fun openAlbumFromTrack(track: Track) {
        if (offlineActive) {
            toast(appText(R.string.msg_albums_are_unavailable_offline))
            return
        }
        if (!track.source.isOnlineService || track.source !in connected) {
            toast(appText(R.string.msg_connect_in_settings_accounts, track.source.label))
            return
        }
        playerExpanded = false
        val directAlbumId = track.albumId?.takeIf { it.isNotBlank() }
            ?: library?.tracks?.firstOrNull { it.key == track.key }?.albumId?.takeIf { it.isNotBlank() }
        if (track.source == Source.YANDEX && directAlbumId != null) {
            detail = CollectionDetail.Album(
                AlbumItem(
                    source = Source.YANDEX,
                    id = directAlbumId,
                    title = track.title,
                    artist = track.artist,
                    coverUrl = track.coverUrl
                )
            )
            return
        }
        toast(appText(R.string.msg_looking_for_the_album))
        uiScope.launch {
            val foundAlbum = runCatching {
                val res = Sources.source(track.source).search("${track.artist} ${track.title}".trim())
                res.albums.firstOrNull()
                    ?: res.tracks.firstOrNull { !it.albumId.isNullOrBlank() }?.let { t ->
                        AlbumItem(t.source, t.albumId!!, t.title, t.artist, coverUrl = t.coverUrl)
                    }
            }.getOrNull()
            if (foundAlbum != null) {
                detail = CollectionDetail.Album(foundAlbum)
            } else {
                toast(appText(R.string.msg_no_album_found_for_this_track))
            }
        }
    }

    fun saveQueueAsPlaylist(name: String, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        model.createDuetPlaylist(name, tracks) { count ->
            toast(when {
                count == null -> appText(R.string.msg_playlist_not_saved_your_queue_is)
                count < tracks.size -> appText(R.string.msg_without_duplicates, name, trackCountLabel(count))
                else -> appText(R.string.msg_playlist_saved, name, trackCountLabel(count))
            })
        }
    }

    fun clearPlayerQueue() {
        checkingFile?.cancel()
        if (player?.isConnected != true) return
        player.sendCustomCommand(PlaybackCommands.STOP_WAVE, Bundle.EMPTY)
        player.sendCustomCommand(PlaybackCommands.RESET_SHUFFLE, Bundle.EMPTY)
        player.stop()
        player.clearMediaItems()
        pendingOpenPlayer = false
        playerExpanded = false
        toast(appText(R.string.msg_queue_cleared))
    }

    fun handleToggleLike(track: Track) {
        model.toggleLike(track, inWave = playerState.waveActive) { outcome ->
            outcome.onSuccess { nowLiked ->
                toast(if (nowLiked) appText(R.string.msg_added_to_favorites) else appText(R.string.msg_removed_from_favorites))
            }.onFailure { err ->
                toast(err.message ?: appText(R.string.msg_couldn_t_update_favorites))
            }
        }
    }

    fun handleDislike(track: Track) {
        model.dislikeTrack(track, inWave = playerState.waveActive) { outcome ->
            outcome.onSuccess {
                toast(if (track.source == Source.YANDEX) appText(R.string.msg_disliked_skipping) else appText(R.string.msg_hidden_from_my_wave_and_favorites))
            }.onFailure { err ->
                toast(err.message ?: appText(R.string.msg_couldn_t_mark_this_track))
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
        if (offlineActive) {
            toast(appText(R.string.msg_my_wave_needs_internet_access_turn))
            return
        }
        if (player?.isConnected != true) {
            toast(appText(R.string.msg_connecting_to_the_player))
            return
        }
        checkingFile?.cancel()
        player.sendCustomCommand(PlaybackCommands.START_WAVE, PlaybackCommands.waveBundle(mode.name))
    }

    val waveResources = LocalResources.current
    var chooseWaveFor by remember { mutableStateOf<Track?>(null) }
    fun requestTrackWave(track: Track, choice: TrackWaveSource) {
        if (player?.isConnected != true) {
            toast(waveResources.getString(R.string.wave_connecting))
            return
        }
        if (offlineActive) {
            toast(waveResources.getString(R.string.wave_offline))
            return
        }
        if (connected.none { it.isOnlineService }) {
            toast(waveResources.getString(R.string.wave_need_service))
            return
        }
        if (choice == TrackWaveSource.ASK) {
            chooseWaveFor = track
            return
        }
        val targets = choice.targets(track.source)
        if (targets.none { it in connected }) {
            val name = if (targets.first() == Source.YANDEX) waveResources.getString(R.string.stats_ya) else "VK"
            toast(waveResources.getString(R.string.wave_need, name))
            return
        }
        checkingFile?.cancel()
        player.sendCustomCommand(
            PlaybackCommands.START_TRACK_WAVE,
            PlaybackCommands.trackWaveBundle(
                serviceName = track.source.name,
                trackId = track.id,
                title = track.title,
                artist = track.artist,
                durationMs = track.duration,
                coverUrl = track.coverUrl,
                choice = choice
            )
        )
        toast(waveResources.getString(R.string.wave_pending))
    }

    fun startTrackWave(track: Track) = requestTrackWave(track, appSettings.trackWaveSource)

    fun rescueAndPlay(track: Track) {
        val other = if (track.source == Source.YANDEX) Source.VK else Source.YANDEX
        if (other !in connected) {
            toast(appText(R.string.msg_connect_for_automatic_fallback, other.label))
            return
        }
        toast(appText(R.string.msg_looking_for_a_match_on, other.label))
        uiScope.launch {
            val twin = Sources.findTwinInOtherService(track)
            if (twin != null) {
                val item = twin.streamSource().asMediaItem()
                TrackRescueRegistry.recordRescued(item.mediaId, twin)
                startQueue(listOf(item), 0)
                toast(appText(R.string.msg_playing_a_match_from, other.label, twin.title))
            } else {
                toast(appText(R.string.msg_no_exact_match_found_on, other.label))
            }
        }
    }

    DuetShell(playerState.currentCoverUrl) {
        if (!playerExpanded || !playerState.hasQueue || signing != null) SystemBarInk()
        Surface(Modifier.fillMaxSize(), color = paper, contentColor = ink) {
            Box(Modifier.fillMaxSize()) {
                if (signing == null) app.duet.mobile.ui.settings.PrivateBackground()
                val pending = signing
                val activeDetail = detail
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    if (pending != null) {
                        SignInPage(pending) { Sources.signing.compareAndSet(pending, null) }
                    } else {
                        BackHandler(enabled = !playerExpanded && activeDetail == null) {
                            val rootTab = startId
                            when {
                                tab == 6 && tab != rootTab -> navigate(rootTab)
                                activeTab == TAB_SETTINGS && settingsSection != null && tab != 6 -> settingsSection = null
                                tab != rootTab -> navigate(rootTab)
                                tab == TAB_FAVORITES && favoritesSection != 0 -> favoritesSection = 0
                                activeTab == TAB_FAVORITES && query.isNotEmpty() -> query = ""
                                activeTab == TAB_FAVORITES && filter != null -> filter = null
                                else -> {
                                    val now = SystemClock.elapsedRealtime()
                                    if (shouldExitOnBack(lastBackPressMs, now)) {
                                        activity?.finish()
                                    } else {
                                        lastBackPressMs = now
                                        toast(appText(R.string.msg_press_again_to_exit))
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
                                    localIds = localIds,
                                    connected = connected,
                                    offlineActive = offlineActive,
                                    downloads = downloads,
                                    observeLocalPlaylistTracks = model::observeDuetPlaylistTracks,
                                    activeMediaId = playerState.currentMediaId,
                                    isPlaying = playerState.playing,
                                    onTogglePlayPause = { togglePlayPause(player) },
                                    isLiked = isLiked,
                                    likeBusy = likeBusy,
                                    onBack = { detail = null },
                                    onPlayTracks = { tracks, idx, shuffled -> startTracks(tracks, idx, shuffled) },
                                    onPlayNext = ::enqueueNext,
                                    onAddToEnd = ::enqueueEnd,
                                    onStartTrackWave = ::startTrackWave,
                                    onToggleLike = ::handleToggleLike,
                                    onDownloadTracks = ::enqueueDownloads,
                                    onRemoveDownload = ::removeDownload,
                                    onAddToPlaylist = { playlistPickerTrack = it },
                                    onOpenArtist = ::openArtistFromTrack,
                                    onOpenAlbum = ::openAlbumFromTrack,
                                    swipeRightPlayNext = appSettings.swipeListRightPlayNext,
                                    swipeLeftAddEnd = appSettings.swipeListLeftAddEnd,
                                    onRemoveFromLocalPlaylist = { plId, key ->
                                        model.removeTrackFromDuetPlaylist(plId, key) { ok ->
                                            toast(appText(if (ok) R.string.msg_removed_from_playlist else R.string.playlist_edit_failed))
                                        }
                                    },
                                    onMoveInLocalPlaylist = { plId, key, delta ->
                                        model.moveTrackInDuetPlaylist(plId, key, delta) { ok ->
                                            if (!ok) toast(appText(R.string.playlist_edit_failed))
                                        }
                                    }
                                )
                            } else {
                                if (connectionError) {
                                    Text(
                                        appText(R.string.msg_couldn_t_connect_to_the_player),
                                        color = gold,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                                val availableRelease = (updateState as? UpdateUiState.Available)?.release
                                    ?.takeIf { it.tagName != appSettings.dismissedUpdateTag }
                                if (availableRelease != null) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp)
                                            .background(sky.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = appText(R.string.msg_duet_is_available, availableRelease.versionName),
                                                color = ink,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(appText(R.string.msg_tap_to_download_the_apk), color = sub, fontSize = 11.sp)
                                        }
                                        TextButton(
                                            onClick = { AppSettingsStore.setDismissedUpdateTag(availableRelease.tagName) },
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text(appText(R.string.msg_later), color = sub, fontSize = 12.sp)
                                        }
                                        Button(
                                            onClick = {
                                                UpdateManager.downloadAndInstall(context, availableRelease, ::toast)
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.heightIn(min = 36.dp)
                                        ) {
                                            Text(appText(R.string.msg_update_app), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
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
                                        val isSectionSyncing = when (favoritesSection) {
                                            0 -> library?.syncing == true
                                            1 -> playlistsState.loading
                                            else -> false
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
                                                if (favoritesSection != 2 && (connected.isNotEmpty() || offlineActive)) {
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
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Row(
                                                        Modifier
                                                            .weight(1f)
                                                            .horizontalScroll(rememberScrollState()),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        val tracksCount = library?.tracks?.size ?: 0
                                                        val playlistsCount = playlistsState.items.size
                                                        val historyCount = historyRows.size
                                                        listOf(
                                                            appText(R.string.msg_tracks) to tracksCount,
                                                            appText(R.string.msg_playlists) to playlistsCount,
                                                            stringResource(R.string.hist_title) to historyCount
                                                        ).forEachIndexed { idx, (label, count) ->
                                                            val selected = favoritesSection == idx
                                                            FilterChip(
                                                                selected = selected,
                                                                onClick = { favoritesSection = idx; tab = TAB_FAVORITES },
                                                                label = {
                                                                    val suffix = if (count > 0) "  $count" else ""
                                                                    Text(label + suffix, color = if (selected) paper else sky)
                                                                },
                                                                shape = CircleShape,
                                                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                                                            )
                                                        }
                                                    }
                                                    IconButton(
                                                        onClick = {
                                                            AppSettingsStore.setOfflineMode(!appSettings.offlineMode)
                                                        },
                                                        modifier = Modifier.size(44.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = PlayerIcons.CloudOff,
                                                            contentDescription = if (offlineActive) appText(R.string.msg_offline_mode_on) else appText(R.string.msg_turn_on_offline_mode),
                                                            tint = if (offlineActive) mint else sub
                                                        )
                                                    }
                                                    if ((connected.isNotEmpty() || offlineActive) && favoritesSection != 2) {
                                                        IconButton(
                                                            onClick = {
                                                                if (favoritesSection == 0) model.refreshAll()
                                                                else model.loadPlaylists(force = true)
                                                            },
                                                            enabled = !isSectionSyncing,
                                                            modifier = Modifier.size(44.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Refresh,
                                                                if (favoritesSection == 0) appText(R.string.msg_refresh) else appText(R.string.msg_refresh_playlists),
                                                                tint = if (isSectionSyncing) sub else sky
                                                            )
                                                        }
                                                    }
                                                }
                                                if (offlineActive) {
                                                    val autoBanner = !appSettings.offlineMode && appSettings.autoOfflineOnNoNetwork && !netStatus.isOnline
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(bottom = 6.dp)
                                                            .background(mint.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(PlayerIcons.CloudOff, null, tint = mint, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(
                                                            text = if (autoBanner) appText(R.string.msg_offline_no_network_local_only)
                                                            else appText(R.string.msg_offline_mode_on_this_device_only),
                                                            color = mint,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        TextButton(
                                                            onClick = {
                                                                if (appSettings.offlineMode) AppSettingsStore.setOfflineMode(false)
                                                                else openOfflineSettings()
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                                        ) {
                                                            Text(
                                                                text = if (appSettings.offlineMode) appText(R.string.msg_go_online) else appText(R.string.msg_settings),
                                                                color = sky,
                                                                fontSize = 12.sp
                                                            )
                                                        }
                                                    }
                                                }
                                                when (favoritesSection) {
                                                    0 -> Catalogue(
                                                        library = library,
                                                        query = query,
                                                        onQuery = { query = it },
                                                        filter = filter,
                                                        onFilter = { filter = it },
                                                        state = list,
                                                        connected = connected,
                                                        offlineActive = offlineActive,
                                                        downloads = downloads,
                                                        hasLocalFolders = localState.folders.isNotEmpty(),
                                                        activeMediaId = playerState.currentMediaId,
                                                        isPlaying = playerState.playing,
                                                        onTogglePlayPause = { togglePlayPause(player) },
                                                        retry = model::retry,
                                                        acceptMassDrop = model::acceptMassDrop,
                                                        playNext = ::enqueueNext,
                                                        addToEnd = ::enqueueEnd,
                                                        unlike = ::handleToggleLike,
                                                        playShuffled = { tracks -> startTracks(tracks, 0, shuffled = true) },
                                                        autoRescueEnabled = appSettings.autoRescueUnavailable,
                                                        onRescueTrack = ::rescueAndPlay,
                                                        onStartTrackWave = ::startTrackWave,
                                                        onDownloadTracks = ::enqueueDownloads,
                                                        onRemoveDownload = ::removeDownload,
                                                        onAddToPlaylist = { playlistPickerTrack = it },
                                                        onOpenArtist = ::openArtistFromTrack,
                                                        onOpenAlbum = ::openAlbumFromTrack,
                                                        librarySort = appSettings.librarySort,
                                                        onSelectSort = AppSettingsStore::setLibrarySort,
                                                        hideDuplicates = appSettings.hideDuplicates,
                                                        duplicatePriority = appSettings.duplicatePriority,
                                                        swipeRightPlayNext = appSettings.swipeListRightPlayNext,
                                                        swipeLeftAddEnd = appSettings.swipeListLeftAddEnd,
                                                        onOpenAccounts = ::openAccounts,
                                                        onOpenOfflineSettings = ::openOfflineSettings
                                                    ) { items, start ->
                                                        startQueue(items, start)
                                                    }
                                                    1 -> PlaylistsView(
                                                        state = playlistsState,
                                                        filter = playlistFilter,
                                                        onFilter = { playlistFilter = it },
                                                        connected = connected,
                                                        offlineActive = offlineActive,
                                                        onOpenAccounts = ::openAccounts,
                                                        onOpenPlaylist = { pl -> detail = CollectionDetail.Playlist(pl) },
                                                        onCreatePlaylist = { name ->
                                                            model.createDuetPlaylist(name) {
                                                                toast(if (it != null) appText(R.string.msg_created_playlist, name) else appText(R.string.msg_couldn_t_create_playlist))
                                                            }
                                                        },
                                                        onRenamePlaylist = { id, newName ->
                                                            model.renameDuetPlaylist(id, newName) { ok ->
                                                                toast(if (ok) appText(R.string.msg_playlist_renamed) else appText(R.string.msg_couldn_t_rename_playlist))
                                                            }
                                                        },
                                                        onDeletePlaylist = { id ->
                                                            model.deleteDuetPlaylist(id) { ok ->
                                                                toast(if (ok) appText(R.string.msg_playlist_deleted) else appText(R.string.msg_couldn_t_delete_playlist))
                                                            }
                                                        }
                                                    )
                                                    else -> HistoryView(
                                                        rows = historyRows,
                                                        localIds = localIds,
                                                        historyEnabled = appSettings.historyEnabled,
                                                        connected = connected,
                                                        offlineActive = offlineActive,
                                                        downloads = downloads,
                                                        activeMediaId = playerState.currentMediaId,
                                                        isPlaying = playerState.playing,
                                                        onTogglePlayPause = { togglePlayPause(player) },
                                                        onPlayTracks = { tracks, idx -> startTracks(tracks, idx, shuffled = false) },
                                                        onPlayNext = ::enqueueNext,
                                                        onAddToEnd = ::enqueueEnd,
                                                        onStartTrackWave = ::startTrackWave,
                                                        onDownloadTrack = { enqueueDownloads(listOf(it)) },
                                                        onRemoveDownload = ::removeDownload,
                                                        onAddToPlaylist = { playlistPickerTrack = it },
                                                        onOpenArtist = ::openArtistFromTrack,
                                                        onOpenAlbum = ::openAlbumFromTrack
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    TAB_SEARCH -> SearchScreen(
                                        state = searchState,
                                        connected = connected,
                                        offlineActive = offlineActive,
                                        downloads = downloads,
                                        activeMediaId = playerState.currentMediaId,
                                        isPlaying = playerState.playing,
                                        onTogglePlayPause = { togglePlayPause(player) },
                                        isLiked = isLiked,
                                        likeBusy = likeBusy,
                                        onQueryChange = model::updateSearchQuery,
                                        onSearch = model::runSearch,
                                        onPlayTrack = { searchSelection = it },
                                        onPlayNext = ::enqueueNext,
                                        onAddToEnd = ::enqueueEnd,
                                        onStartTrackWave = ::startTrackWave,
                                        onToggleLike = ::handleToggleLike,
                                        onDownloadTrack = { enqueueDownloads(listOf(it)) },
                                        onRemoveDownload = ::removeDownload,
                                        onAddToPlaylist = { playlistPickerTrack = it },
                                        onOpenTrackArtist = ::openArtistFromTrack,
                                        onOpenTrackAlbum = ::openAlbumFromTrack,
                                        swipeRightPlayNext = appSettings.swipeListRightPlayNext,
                                        swipeLeftAddEnd = appSettings.swipeListLeftAddEnd,
                                        onOpenPlaylist = { pl -> detail = CollectionDetail.Playlist(pl) },
                                        onOpenAlbum = { alb -> detail = CollectionDetail.Album(alb) },
                                        onOpenArtist = { art -> detail = CollectionDetail.Artist(art) },
                                        onOpenAccounts = ::openAccounts
                                    )

                                    else -> SettingsScreen(
                                        section = settingsSection,
                                        onSelectSection = { if (tab == 6 && it == null) navigate(TAB_SETTINGS) else settingsSection = it },
                                        library = library,
                                        playlistsState = playlistsState,
                                        appSettings = appSettings,
                                        connected = connected,
                                        queueTrackCount = playerState.items.size,
                                        historyRows = historyRows,
                                        onPlayTop = { tracks, index -> startTracks(tracks, index) },
                                        canPlayTop = ::canQueueTrack,
                                        retry = model::retry,
                                        acceptMassDrop = model::acceptMassDrop,
                                        refreshService = model::refreshService,
                                        onClearVkDisliked = {
                                            Sources.clearVkDisliked { ok ->
                                                toast(appText(if (ok) R.string.msg_hidden_vk_tracks_restored_to_my else R.string.action_clear_failed))
                                            }
                                        },
                                        onClearSearchHistory = {
                                            model.clearSearchHistory {
                                                toast(appText(R.string.msg_search_history_cleared))
                                            }
                                        },
                                        onClearPlayHistory = {
                                            model.clearHistory { ok ->
                                                toast(appText(if (ok) R.string.msg_listening_history_cleared else R.string.action_clear_failed))
                                            }
                                        },
                                        onPlaySamples = ::playSamples,
                                        onShowToast = ::toast
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = playerState.hasQueue,
                            enter = design.panelEnter(),
                            exit = design.panelExit()
                        ) {
                            PlayerTheme { MiniPlayer(
                                state = playerState,
                                player = player,
                                onExpand = { playerExpanded = true }
                            ) }
                        }

                        ScreenNavigation(tab, favoritesSection) { id ->
                            detail = null
                            navigate(id)
                        }
                    }
                }

                AnimatedVisibility(
                    visible = playerExpanded && playerState.hasQueue && pending == null,
                    enter = design.panelEnter(),
                    exit = design.panelExit(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    PlayerTheme { FullPlayer(
                        state = playerState,
                        player = player,
                        connected = connected,
                        offlineActive = offlineActive,
                        downloads = downloads,
                        isLiked = isLiked,
                        likeBusy = likeBusy,
                        onToggleLike = ::handleToggleLike,
                        onDislike = ::handleDislike,
                        onStartTrackWave = ::startTrackWave,
                        onDownloadTrack = { enqueueDownloads(listOf(it)) },
                        onRemoveDownload = ::removeDownload,
                        onAddToPlaylist = { playlistPickerTrack = it },
                        onOpenArtist = ::openArtistFromTrack,
                        onOpenAlbum = ::openAlbumFromTrack,
                        onSaveQueueAsPlaylist = ::saveQueueAsPlaylist,
                        onClearQueue = ::clearPlayerQueue,
                        swipeCoverNext = appSettings.swipeCoverNext,
                        swipeCoverPrev = appSettings.swipeCoverPrev,
                        keepScreenOn = appSettings.keepScreenOnInPlayer,
                        onCollapse = { playerExpanded = false }
                    ) }
                }

                chooseWaveFor?.let { seed ->
                    AlertDialog(
                        onDismissRequest = { chooseWaveFor = null },
                        title = { Text(stringResource(R.string.wave_pref)) },
                        text = {
                            Column {
                                Text(listOf(seed.artist, seed.title).filter(String::isNotBlank).joinToString(" — "),
                                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                for (choice in listOf(TrackWaveSource.YANDEX, TrackWaveSource.VK)) {
                                    val source = choice.targets(seed.source).single()
                                    TextButton(
                                        enabled = source in connected && !offlineActive,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        onClick = {
                                            chooseWaveFor = null
                                            requestTrackWave(seed, choice)
                                        }
                                    ) {
                                        Text(if (source == Source.YANDEX) stringResource(R.string.stats_ya) else "VK")
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { chooseWaveFor = null }) { Text(stringResource(R.string.wave_close)) }
                        }
                    )
                }

                playlistPickerTrack?.let { pickTrack ->
                    PlaylistPickerDialog(
                        track = pickTrack,
                        duetPlaylists = duetPlaylists,
                        onDismiss = { playlistPickerTrack = null },
                        onSelectPlaylist = { pl ->
                            playlistPickerTrack = null
                            model.addTrackToDuetPlaylist(pl.id, pickTrack) { added ->
                                toast(when (added) {
                                    true -> appText(R.string.msg_added_to, pl.title)
                                    false -> appText(R.string.msg_track_already_in, pl.title)
                                    null -> appText(R.string.msg_couldn_t_save_track)
                                })
                            }
                        },
                        onCreateAndAdd = { newName ->
                            playlistPickerTrack = null
                            model.createDuetPlaylist(newName, listOf(pickTrack)) {
                                toast(if (it == 1) appText(R.string.msg_created_and_added_track, newName) else appText(R.string.msg_couldn_t_save_playlist))
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DuetShell(cover: String?, content: @Composable () -> Unit) {
    val ui by AppSettingsStore.interfaceSettings.collectAsStateWithLifecycle()
    DuetResources(ui.language) { app.duet.mobile.ui.settings.PrivateStyle(ui) { LiveTheme(ui, cover, content) } }
}
