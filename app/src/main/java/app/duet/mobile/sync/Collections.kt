package app.duet.mobile.sync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.duet.mobile.core.GlobalSearchResult
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveFeedbackEvent
import app.duet.mobile.core.WaveMode
import app.duet.mobile.core.WaveTuning
import app.duet.mobile.database.DuetPlaylistRow
import app.duet.mobile.database.DuetPlaylistTrackRow
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.queue.localId
import app.duet.mobile.settings.effectiveOfflineMode
import app.duet.mobile.sources.Account
import app.duet.mobile.sources.MusicSource
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.duet.mobile.core.weave
import app.duet.mobile.database.LibraryDatabase
import app.duet.mobile.database.LibraryIssue
import app.duet.mobile.database.LibraryPart
import app.duet.mobile.database.LibraryRepository
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.previewId
import app.duet.mobile.queue.vkId
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Library(
    val tracks: List<Track> = emptyList(),
    val message: String? = null,
    val warnings: Map<Source, String> = emptyMap(),
    val syncing: Boolean = false,
    val syncingServices: Set<Source> = emptySet(),
    val lastSyncedAt: Map<Source, Long> = emptyMap(),
    val massDropServices: Set<Source> = emptySet(),
    // Only IDs explicitly paired by VK on successful addition, never guesses from metadata.
    internal val vkCopies: Map<String, String> = emptyMap()
) {
    val counts = tracks.groupingBy { it.source }.eachCount()
    val unavailableCounts = tracks.filter { !it.available }.groupingBy { it.source }.eachCount()

    private val byKey: Map<String, Track> = tracks.associateBy { it.key }
    internal fun findLikedTwin(track: Track): Track? =
        byKey[track.key] ?: if (track.source == Source.VK)
            vkCopies[track.id]?.let { byKey["VK:$it"] } else null

    internal fun isLiked(track: Track): Boolean = findLikedTwin(track) != null
}

/** A response belongs to the login that started it, even after re-login with the same name. */
internal class FavoriteSession(private val source: MusicSource, private val account: Account) {
    val owner = requireNotNull(account.libraryOwner)
    fun active() = source.isConnected() && source.getAccount() === account
    fun ensureActive() {
        if (!active()) throw CancellationException("Account changed")
    }

    suspend fun apply(track: Track, existing: Track?, dislike: Boolean): Track {
        ensureActive()
        val result = if (dislike) {
            source.dislike(track, existing)
            existing ?: track
        } else source.setLiked(track, existing == null, existing)
        ensureActive()
        return result
    }
}

internal fun parseMediaKey(mediaId: String): Pair<Source, String>? =
    fullId(mediaId)?.let { Source.YANDEX to it }
        ?: previewId(mediaId)?.let { Source.YANDEX to it }
        ?: vkId(mediaId)?.let { Source.VK to it }
        ?: localId(mediaId)?.let { Source.LOCAL to it }

internal fun DuetPlaylistTrackRow.toTrackOrNull(): Track? {
    val src = runCatching { Source.valueOf(service) }.getOrNull() ?: return null
    val resolvedCover = DownloadManager.offlineCoverForTrackKey(trackKey) ?: coverUrl
    return runCatching {
        Track(
            source = src,
            id = trackId,
            title = title,
            artist = artist,
            duration = durationMs.coerceAtLeast(0L),
            albumId = albumId,
            available = true,
            coverUrl = resolvedCover,
            localUri = localUri
        )
    }.getOrNull()
}

internal fun Track.toDuetPlaylistRow(playlistId: String, position: Int): DuetPlaylistTrackRow =
    DuetPlaylistTrackRow(
        playlistId = playlistId,
        trackKey = key,
        position = position,
        service = source.name,
        trackId = id,
        title = title,
        artist = artist,
        durationMs = duration.coerceAtLeast(0L),
        albumId = albumId,
        coverUrl = coverUrl,
        localUri = localUri
    )

internal data class PlaylistsState(
    val items: List<PlaylistItem> = emptyList(),
    val loading: Boolean = false,
    val warnings: Map<Source, String> = emptyMap()
)

internal data class SearchUiState(
    val query: String = "",
    val lastQueried: String = "",
    val loading: Boolean = false,
    val result: GlobalSearchResult = GlobalSearchResult(),
    val searched: Boolean = false,
    val recent: List<String> = emptyList()
)

internal data class WaveTuningState(
    val tuning: WaveTuning? = null,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null
)

private data class SyncTrigger(
    val seq: Int = 0,
    val force: Boolean = false,
    val allowMassDrop: Boolean = false
)

class Collections(app: Application) : AndroidViewModel(app) {
    val library = MutableStateFlow<Library?>(null)
    internal val playlists = MutableStateFlow(PlaylistsState())
    internal val search = MutableStateFlow(SearchUiState())
    internal val waveTuning = MutableStateFlow(WaveTuningState())
    internal val likeBusy = MutableStateFlow<Set<String>>(emptySet())

    private val db = LibraryDatabase.open(app)
    private val libraryDao = db.library()
    private val historyDao = db.history()
    private val duetPlaylistDao = db.duetPlaylists()
    private val repository = LibraryRepository(libraryDao)
    internal val history: StateFlow<List<PlayHistoryRow>> = historyDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    internal val offlineActive: StateFlow<Boolean> = combine(
        AppSettingsStore.state,
        NetworkMonitor.status
    ) { settings, net ->
        effectiveOfflineMode(settings.offlineMode, settings.autoOfflineOnNoNetwork, net.isOnline)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    internal val duetPlaylists: StateFlow<List<PlaylistItem>> = combine(
        duetPlaylistDao.observePlaylists(),
        duetPlaylistDao.observeAllPlaylistTracks()
    ) { rows, allTracks ->
        val byPl = allTracks.groupBy { it.playlistId }
        rows.map { row ->
            val list = byPl[row.id].orEmpty()
            val cover = list.firstNotNullOfOrNull { tr ->
                DownloadManager.offlineCoverForTrackKey(tr.trackKey) ?: tr.coverUrl
            }
            PlaylistItem(
                source = Source.LOCAL,
                id = row.id,
                title = row.title,
                subtitle = "Плейлист Дуэта",
                trackCount = list.size,
                coverUrl = cover,
                isLocalDuetPlaylist = true
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    internal fun observeDuetPlaylistTracks(playlistId: String): Flow<List<Track>> =
        duetPlaylistDao.observeAllPlaylistTracks().map { all ->
            all.filter { it.playlistId == playlistId }.mapNotNull { it.toTrackOrNull() }
        }

    internal suspend fun loadDuetPlaylistTracks(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        duetPlaylistDao.getTracks(playlistId).mapNotNull { it.toTrackOrNull() }
    }

    internal fun createDuetPlaylist(
        title: String,
        initialTracks: List<Track> = emptyList(),
        onDone: (Int?) -> Unit
    ) {
        val clean = title.trim().ifEmpty { "Новый плейлист" }
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val now = System.currentTimeMillis()
        viewModelScope.launch(Dispatchers.IO) {
            val count = runCatching {
                duetPlaylistDao.createWithTracks(
                    DuetPlaylistRow(id, clean, now, now),
                    initialTracks.mapIndexed { i, t -> t.toDuetPlaylistRow(id, i) }
                )
            }.getOrNull()
            withContext(Dispatchers.Main) { onDone(count) }
        }
    }

    internal fun renameDuetPlaylist(playlistId: String, title: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                title.isNotBlank() && duetPlaylistDao.renamePlaylist(playlistId, title.trim(), System.currentTimeMillis()) == 1
            }.getOrDefault(false)
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    internal fun deleteDuetPlaylist(playlistId: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching { duetPlaylistDao.deletePlaylist(playlistId) == 1 }.getOrDefault(false)
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    internal fun addTrackToDuetPlaylist(playlistId: String, track: Track, onDone: (Boolean?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val added = runCatching {
                duetPlaylistDao.addTracks(playlistId, listOf(track.toDuetPlaylistRow(playlistId, 0)), System.currentTimeMillis()) > 0
            }.getOrNull()
            withContext(Dispatchers.Main) { onDone(added) }
        }
    }

    internal fun removeTrackFromDuetPlaylist(playlistId: String, trackKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { duetPlaylistDao.removeTrackAndReindex(playlistId, trackKey, System.currentTimeMillis()) }
        }
    }

    internal fun moveTrackInDuetPlaylist(playlistId: String, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { duetPlaylistDao.moveTrack(playlistId, fromIndex, toIndex, System.currentTimeMillis()) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { historyDao.clearAll() }
        }
    }
    private class Loaded(val ownerKey: String?, val part: LibraryPart)
    private val live = mutableMapOf<Source, Loaded>()
    private val libraryLocks = Source.ONLINE_SERVICES.associateWith { Mutex() }
    private var vkCopies = emptyMap<String, String>()
    private val syncing = mutableSetOf<Source>()
    private val lastSyncedAtMs = mutableMapOf<Source, Long>()
    private val triggers = Source.ONLINE_SERVICES.associateWith { MutableStateFlow(SyncTrigger()) }
    private var cloudPlaylists: List<PlaylistItem> = emptyList()
    private var cloudPlaylistsLoading: Boolean = false
    private var cloudPlaylistsWarnings: Map<Source, String> = emptyMap()
    private var playlistsJob: Job? = null
    private var searchJob: Job? = null
    private var tuningJob: Job? = null

    fun retry(service: Source) {
        if (!service.isOnlineService) return
        bump(service, force = true, allowMassDrop = false)
    }

    fun acceptMassDrop(service: Source) {
        if (!service.isOnlineService) return
        bump(service, force = true, allowMassDrop = true)
    }

    fun refreshAll() {
        if (offlineActive.value) {
            LocalAudioManager.rescanAll()
            DownloadManager.verifyFilesAsync()
            return
        }
        for (service in Source.ONLINE_SERVICES) {
            if (Sources.source(service).isConnected() && service !in syncing) {
                bump(service, force = true, allowMassDrop = false)
            }
        }
        loadPlaylists(force = true)
    }

    fun refreshService(service: Source) {
        if (!service.isOnlineService) return
        if (Sources.source(service).isConnected() && service !in syncing) {
            bump(service, force = true, allowMassDrop = false)
        }
        loadPlaylists(force = true)
    }

    /** Level-2 foreground sync: quietly re-check according to user's AutoSyncPolicy, never blocking UI. */
    fun onForeground() {
        if (offlineActive.value) return
        if (AppSettingsStore.state.value.uncensorEnabled) {
            Sources.refreshUncensorNow(force = false)
        }
        val intervalMs = AppSettingsStore.state.value.autoSyncPolicy.intervalMs ?: return
        val now = System.currentTimeMillis()
        for (service in Source.ONLINE_SERVICES) {
            if (!Sources.source(service).isConnected() || service in syncing) continue
            val issue = live[service]?.part?.issue
            val last = lastSyncedAtMs[service] ?: 0L
            val needsCheck = issue != null || (last > 0L && now - last >= intervalMs)
            if (needsCheck) {
                bump(service, force = issue != null, allowMassDrop = false)
            }
        }
    }

    private fun publishPlaylists() {
        val local = duetPlaylists.value
        val items = if (offlineActive.value) local else local + cloudPlaylists
        playlists.value = PlaylistsState(
            items = items,
            loading = !offlineActive.value && cloudPlaylistsLoading,
            warnings = if (offlineActive.value) emptyMap() else cloudPlaylistsWarnings
        )
    }

    internal fun loadPlaylists(force: Boolean = false) {
        playlistsJob?.cancel()
        if (offlineActive.value) {
            cloudPlaylistsLoading = false
            publishPlaylists()
            return
        }
        playlistsJob = viewModelScope.launch {
            val connected = Sources.connections.value.filter { it.connected }.map { it.service }
            if (connected.isEmpty()) {
                cloudPlaylists = emptyList()
                cloudPlaylistsLoading = false
                cloudPlaylistsWarnings = emptyMap()
                publishPlaylists()
                return@launch
            }
            cloudPlaylistsLoading = true
            cloudPlaylistsWarnings = emptyMap()
            publishPlaylists()
            val yaDeferred = if (Source.YANDEX in connected) async {
                runCatching { Sources.yandex.playlists(force) }
            } else null
            val vkDeferred = if (Source.VK in connected) async {
                runCatching { Sources.vk.playlists(force) }
            } else null

            val warnings = linkedMapOf<Source, String>()
            val yaList = yaDeferred?.await()?.fold(
                onSuccess = { it },
                onFailure = { err ->
                    if (err is SessionExpiredError) Sources.markExpired(Source.YANDEX)
                    warnings[Source.YANDEX] = "Яндекс: ${err.message ?: "не удалось загрузить плейлисты"}"
                    emptyList()
                }
            ).orEmpty()
            val vkList = vkDeferred?.await()?.fold(
                onSuccess = { it },
                onFailure = { err ->
                    if (err is SessionExpiredError) Sources.markExpired(Source.VK)
                    warnings[Source.VK] = "VK: ${err.message ?: "не удалось загрузить плейлисты"}"
                    emptyList()
                }
            ).orEmpty()

            cloudPlaylists = weave(yaList, vkList)
            cloudPlaylistsLoading = false
            cloudPlaylistsWarnings = warnings
            publishPlaylists()
        }
    }

    internal fun updateSearchQuery(query: String) {
        val trimmed = query.trim()
        search.value = search.value.copy(query = query)
        if (trimmed.isEmpty()) {
            searchJob?.cancel()
            search.value = search.value.copy(
                lastQueried = "",
                loading = false,
                result = GlobalSearchResult(),
                searched = false
            )
        }
    }

    internal fun runSearch(rawQuery: String = search.value.query) {
        val q = rawQuery.trim()
        search.value = search.value.copy(query = rawQuery)
        if (q.isEmpty()) {
            searchJob?.cancel()
            search.value = search.value.copy(
                lastQueried = "",
                loading = false,
                result = GlobalSearchResult(),
                searched = false
            )
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val recent = (listOf(q) + search.value.recent.filterNot { it.equals(q, ignoreCase = true) }).take(8)
            search.value = search.value.copy(lastQueried = q, loading = true, recent = recent)
            AppSettingsStore.saveRecentSearches(recent)
            try {
                val res = Sources.globalSearch(q)
                search.value = search.value.copy(loading = false, result = res, searched = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                search.value = search.value.copy(
                    loading = false,
                    searched = true,
                    result = GlobalSearchResult(errors = mapOf(Source.YANDEX to (e.message ?: "Ошибка поиска")))
                )
            }
        }
    }

    fun clearSearchHistory() {
        search.value = search.value.copy(recent = emptyList())
        AppSettingsStore.clearRecentSearches()
    }

    internal fun loadWaveTuning(force: Boolean = false) {
        if (!Sources.yandex.isConnected()) {
            waveTuning.value = WaveTuningState()
            return
        }
        if (!force && waveTuning.value.tuning != null) return
        tuningJob?.cancel()
        tuningJob = viewModelScope.launch {
            waveTuning.value = waveTuning.value.copy(loading = true, error = null)
            try {
                val tuning = Sources.yandex.waveTuning()
                waveTuning.value = WaveTuningState(tuning = tuning, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredError) {
                Sources.markExpired(Source.YANDEX)
                waveTuning.value = WaveTuningState()
            } catch (e: Exception) {
                waveTuning.value = waveTuning.value.copy(
                    loading = false,
                    error = e.message ?: "Не удалось загрузить настройки волны"
                )
            }
        }
    }

    internal fun updateWaveTuning(key: String, value: String, onSaved: () -> Unit = {}) {
        val current = waveTuning.value.tuning ?: return
        val optimistic = current.copy(values = current.values + (key to value))
        waveTuning.value = waveTuning.value.copy(tuning = optimistic, saving = true, error = null)
        viewModelScope.launch {
            try {
                val ok = Sources.yandex.setWaveTuning(mapOf(key to value))
                if (ok) {
                    waveTuning.value = waveTuning.value.copy(saving = false)
                    onSaved()
                } else {
                    waveTuning.value = waveTuning.value.copy(
                        tuning = current,
                        saving = false,
                        error = "Яндекс не принял настройку волны"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredError) {
                Sources.markExpired(Source.YANDEX)
                waveTuning.value = WaveTuningState()
            } catch (e: Exception) {
                waveTuning.value = waveTuning.value.copy(
                    tuning = current,
                    saving = false,
                    error = e.message ?: "Ошибка сохранения настроек"
                )
            }
        }
    }

    internal fun toggleLike(
        track: Track,
        inWave: Boolean = false,
        onDone: (Result<Boolean>) -> Unit = {}
    ) {
        react(track, inWave, dislike = false, onDone)
    }

    internal fun dislikeTrack(
        track: Track,
        inWave: Boolean = false,
        onDone: (Result<Unit>) -> Unit = {}
    ) {
        react(track, inWave, dislike = true) { onDone(it.map { Unit }) }
    }

    private fun react(track: Track, inWave: Boolean, dislike: Boolean, onDone: (Result<Boolean>) -> Unit) {
        val service = track.source
        if (!service.isOnlineService) {
            onDone(Result.failure(IllegalStateException("Локальный файл уже хранится на телефоне")))
            return
        }
        val src = Sources.source(service)
        val account = src.getAccount()
        if (!src.isConnected() || account?.libraryOwner == null) {
            onDone(Result.failure(IllegalStateException("${service.label}: проверьте вход в аккаунт")))
            return
        }
        val session = FavoriteSession(src, account)
        val existing = library.value?.findLikedTwin(track)
        val adding = !dislike && existing == null
        val busyKeys = setOf(track.key, existing?.key ?: track.key)
        if (busyKeys.any { it in likeBusy.value }) return
        likeBusy.value = likeBusy.value + busyKeys
        viewModelScope.launch {
            try {
                libraryLocks.getValue(service).withLock {
                    session.ensureActive()
                    val loaded = live[service]
                    check(loaded != null && loaded.ownerKey == session.owner.key &&
                        library.value?.findLikedTwin(track)?.id == existing?.id) {
                        "Избранное изменилось или ещё загружается. Повторите действие."
                    }
                    val result = session.apply(track, existing, dislike)
                    if (service == Source.VK) {
                        vkCopies = if (adding && result.id != track.id) vkCopies + (track.id to result.id)
                        else vkCopies.filterNot { it.key == track.id || it.value == result.id }
                    }
                    if (adding || existing != null) patchLocalLibrary(session, loaded, result, adding)
                }
                session.ensureActive()
                if (inWave && service == Source.YANDEX && (adding || dislike)) {
                    val event = if (adding) WaveFeedbackEvent.LIKE else WaveFeedbackEvent.DISLIKE
                    launch { if (session.active()) runCatching { src.waveFeedback(event, track.id) } }
                }
                onDone(Result.success(adding))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!session.active()) return@launch
                if (e is SessionExpiredError) Sources.markExpired(service)
                else retry(service) // the server may have applied only part of the change
                onDone(Result.failure(e))
            } finally {
                likeBusy.value = likeBusy.value - busyKeys
            }
        }
    }

    private suspend fun patchLocalLibrary(session: FavoriteSession, loaded: Loaded, track: Track, add: Boolean) {
        val service = track.source
        val filtered = loaded.part.tracks.filterNot { it.id == track.id }
        val updated = if (add) listOf(track) + filtered else filtered
        var issue = loaded.part.issue
        // Never promote an incomplete first load to a valid database snapshot on a like.
        if (issue == null) {
            try {
                withContext(Dispatchers.IO) { libraryDao.replace(session.owner, updated) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                issue = LibraryIssue.STORAGE
            }
        }
        session.ensureActive()
        live[service] = Loaded(session.owner.key, LibraryPart(updated, issue))
        publish()
        if (issue != null && issue != LibraryIssue.STORAGE) retry(service)
    }

    private fun bump(service: Source, force: Boolean, allowMassDrop: Boolean) {
        val flow = triggers.getValue(service)
        flow.value = SyncTrigger(flow.value.seq + 1, force = force, allowMassDrop = allowMassDrop)
    }

    init {
        Sources.init(app)
        AppSettingsStore.init(app)
        NetworkMonitor.init(app)
        DownloadManager.init(app)
        LocalAudioManager.init(app)
        LyricsRepository.init(app)
        viewModelScope.launch {
            duetPlaylists.collect { publishPlaylists() }
        }
        viewModelScope.launch {
            combine(
                offlineActive,
                DownloadManager.state,
                LocalAudioManager.state
            ) { off, dl, loc -> Triple(off, dl.doneItems, loc) }
                .distinctUntilChanged()
                .collect {
                    publish()
                    publishPlaylists()
                }
        }
        viewModelScope.launch {
            AppSettingsStore.state
                .map { it.recentSearches }
                .distinctUntilChanged()
                .collect { saved ->
                    if (search.value.recent != saved) {
                        search.value = search.value.copy(recent = saved)
                    }
                }
        }
        viewModelScope.launch {
            Sources.initialized.collect { ready ->
                if (ready) publish()
            }
        }
        // Keep playlists & Yandex wave tuning synced with service connection changes.
        viewModelScope.launch {
            Sources.connections
                .map { state -> state.map { it.service to (it.connected to it.account?.libraryOwner?.key) } }
                .distinctUntilChanged()
                .collect {
                    loadPlaylists(force = false)
                    if (Sources.yandex.isConnected()) {
                        loadWaveTuning(force = false)
                    } else {
                        waveTuning.value = WaveTuningState()
                    }
                }
        }
        // A slow source must not hold up the other tab or publish after a disconnect.
        for (service in Source.ONLINE_SERVICES) viewModelScope.launch {
            Sources.connections.map { state -> state.first { it.service == service } }
                .map { it.connected to it.account?.libraryOwner }
                .distinctUntilChanged()
                .combine(triggers.getValue(service)) { conn, trigger -> conn to trigger }
                .collectLatest { (conn, trigger) ->
                    val (connected, owner) = conn
                    val ownerKey = owner?.key
                    if (!connected || live[service]?.ownerKey != ownerKey) {
                        if (service == Source.VK) vkCopies = emptyMap()
                        live.remove(service)
                        lastSyncedAtMs.remove(service)
                    }
                    syncing.remove(service)
                    publish()
                    if (!connected) return@collectLatest

                    val source = Sources.source(service)
                    fun active() = source.isConnected() && source.getAccount()?.libraryOwner?.key == ownerKey
                    syncing.add(service)
                    publish()
                    try {
                        libraryLocks.getValue(service).withLock {
                            if (!active()) return@withLock
                            repository.refresh(
                                service = service,
                                owner = owner,
                                previous = live[service]?.part?.tracks,
                                allowMassDrop = trigger.allowMassDrop,
                                fetch = { known ->
                                    if (!active()) throw CancellationException("Account changed")
                                    val result = source.likedTracks(known, force = trigger.force)
                                    if (!active()) throw CancellationException("Account changed")
                                    result
                                },
                                show = { part ->
                                    if (!active()) return@refresh
                                    if (part.issue == LibraryIssue.AUTH_EXPIRED) {
                                        Sources.markExpired(service)
                                        return@refresh
                                    }
                                    live[service] = Loaded(ownerKey, part)
                                    if (part.issue == null) lastSyncedAtMs[service] = System.currentTimeMillis()
                                    publish()
                                }
                            )
                        }
                    } finally {
                        syncing.remove(service)
                        publish()
                    }
                }
        }
    }

    private fun publish() {
        val isOffline = offlineActive.value
        val localTracks = LocalAudioManager.tracksForMode(offlineActive = isOffline)
        val downloadedTracks = DownloadManager.downloadedAsTracks()

        if (!Sources.initialized.value && live.isEmpty() && localTracks.isEmpty() && downloadedTracks.isEmpty()) return

        if (isOffline) {
            val doneKeys = DownloadManager.state.value.doneTrackKeys
            // Keep library order for downloaded favorites, then append downloaded tracks from playlists/search.
            val favDownloaded = weave(
                live[Source.YANDEX]?.part?.tracks.orEmpty(),
                live[Source.VK]?.part?.tracks.orEmpty()
            ).filter { it.key in doneKeys }.map { t ->
                val localCover = DownloadManager.offlineCoverForTrackKey(t.key)
                if (localCover != null) t.copy(available = true, coverUrl = localCover) else t.copy(available = true)
            }
            val seen = favDownloaded.mapTo(HashSet()) { it.key }
            val extraDownloaded = downloadedTracks.filter { it.key !in seen }
            val combinedOffline = favDownloaded + extraDownloaded + localTracks
            library.value = Library(
                tracks = combinedOffline,
                message = if (combinedOffline.isEmpty()) {
                    "В оффлайн-режиме пока пусто. Скачайте треки или добавьте папку телефона в «Настройках → Загрузки и оффлайн»."
                } else null,
                warnings = emptyMap(),
                syncing = LocalAudioManager.state.value.scanning,
                syncingServices = emptySet(),
                lastSyncedAt = lastSyncedAtMs.toMap(),
                vkCopies = vkCopies,
                massDropServices = emptySet()
            )
            return
        }

        val warnings = mutableMapOf<Source, String>()
        val massDrops = mutableSetOf<Source>()
        val connections = Sources.connections.value
        fun part(service: Source): List<Track> {
            val connection = connections.first { it.service == service }
            if (!connection.connected) return emptyList()
            val ownerKey = connection.account?.libraryOwner?.key
            val part = live[service]?.takeIf { it.ownerKey == ownerKey }?.part ?: return emptyList()
            val reason = when (part.issue) {
                LibraryIssue.NETWORK -> if (part.tracks.isEmpty()) "Не удалось загрузить избранное."
                    else "Нет обновления. Показана сохранённая копия."
                LibraryIssue.INCOMPLETE -> "Получена только часть списка. Сохранённая копия не заменена."
                LibraryIssue.MASS_DROP -> {
                    massDrops.add(service)
                    "Сервис вернул заметно меньше треков (>20%). Сохранённая копия не заменена."
                }
                LibraryIssue.STORAGE -> "Ошибка локальной базы. Копия может быть неактуальна."
                LibraryIssue.NO_OWNER -> "Аккаунт не определён. Список не сохранён."
                LibraryIssue.AUTH_EXPIRED -> "Сессия истекла — войдите в сервис заново."
                null -> null
            }
            if (reason != null) warnings[service] = "${service.label}: $reason"
            return part.tracks
        }
        val onlineTracks = weave(part(Source.YANDEX), part(Source.VK))
        val tracks = onlineTracks + localTracks
        val showConnectHint = connections.none { it.connected } && localTracks.isEmpty()
        library.value = Library(
            tracks = tracks,
            message = "Подключи аккаунт в «Настройках → Аккаунты» или добавь папку телефона.".takeIf { showConnectHint },
            warnings = warnings,
            syncing = syncing.isNotEmpty() || LocalAudioManager.state.value.scanning,
            syncingServices = syncing.toSet(),
            lastSyncedAt = lastSyncedAtMs.toMap(),
            vkCopies = vkCopies,
            massDropServices = massDrops
        )
    }
}
