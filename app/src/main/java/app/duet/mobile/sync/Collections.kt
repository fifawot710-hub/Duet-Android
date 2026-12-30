package app.duet.mobile.sync

import app.duet.mobile.appText
import app.duet.mobile.AppStrings
import androidx.compose.runtime.snapshotFlow
import app.duet.mobile.R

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
import app.duet.mobile.database.DropProposal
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
import kotlinx.coroutines.ensureActive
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
    val proposal: DropProposal? = null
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
                subtitle = appText(R.string.msg_duet_playlist),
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
        val clean = title.trim().ifEmpty { appText(R.string.msg_new_playlist) }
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

    private val playlistDispatcher = Dispatchers.IO.limitedParallelism(1)

    private fun persistChange(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        onDone: (Boolean) -> Unit,
        block: () -> Unit
    ) {
        viewModelScope.launch {
            val ok = try {
                withContext(dispatcher) { block() }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            onDone(ok)
        }
    }

    internal fun removeTrackFromDuetPlaylist(playlistId: String, trackKey: String, onDone: (Boolean) -> Unit) =
        persistChange(playlistDispatcher, onDone) {
            duetPlaylistDao.removeTrackAndReindex(playlistId, trackKey, System.currentTimeMillis())
        }

    internal fun moveTrackInDuetPlaylist(playlistId: String, trackKey: String, delta: Int, onDone: (Boolean) -> Unit) =
        persistChange(playlistDispatcher, onDone) {
            duetPlaylistDao.moveTrack(playlistId, trackKey, delta, System.currentTimeMillis())
        }

    fun clearHistory(onDone: (Boolean) -> Unit) =
        persistChange(app.duet.mobile.database.historyDispatcher, onDone) { historyDao.clearAll() }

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
        bump(service, force = true, proposal = null)
    }

    fun acceptMassDrop(service: Source) {
        if (!service.isOnlineService) return
        val proposal = live[service]?.part?.proposal ?: return
        bump(service, force = true, proposal = proposal)
    }

    fun refreshAll() {
        if (offlineActive.value) {
            LocalAudioManager.rescanAll()
            DownloadManager.verifyFilesAsync()
            return
        }
        for (service in Source.ONLINE_SERVICES) {
            if (Sources.source(service).isConnected() && service !in syncing) {
                bump(service, force = true, proposal = null)
            }
        }
        loadPlaylists(force = true)
    }

    fun refreshService(service: Source) {
        if (!service.isOnlineService) return
        if (Sources.source(service).isConnected() && service !in syncing) {
            bump(service, force = true, proposal = null)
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
                bump(service, force = issue != null, proposal = null)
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
        if (offlineActive.value || AppSettingsStore.state.value.offlineMode) {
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
            val identities = connected.associateWith { Sources.source(it).getAccount() }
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
                    if (err is SessionExpiredError) Sources.markExpired(Source.YANDEX, identities[Source.YANDEX])
                    warnings[Source.YANDEX] = appText(R.string.msg_yandex_581, err.message ?: appText(R.string.msg_couldn_t_load_playlists))
                    emptyList()
                }
            ).orEmpty()
            val vkList = vkDeferred?.await()?.fold(
                onSuccess = { it },
                onFailure = { err ->
                    if (err is SessionExpiredError) Sources.markExpired(Source.VK, identities[Source.VK])
                    warnings[Source.VK] = "VK: ${err.message ?: appText(R.string.msg_couldn_t_load_playlists)}"
                    emptyList()
                }
            ).orEmpty()

            if (identities.any { (service, initial) -> Sources.source(service).getAccount()?.libraryOwner != initial?.libraryOwner }) {
                cloudPlaylistsLoading = false
                publishPlaylists()
                return@launch
            }
            cloudPlaylists = weave(yaList, vkList)
            cloudPlaylistsLoading = false
            cloudPlaylistsWarnings = warnings
            publishPlaylists()
        }
    }

    internal fun updateSearchQuery(query: String) {
        val trimmed = query.trim()
        search.value = search.value.copy(query = query)
        if (trimmed != search.value.lastQueried && search.value.loading) {
            searchJob?.cancel()
            search.value = search.value.copy(lastQueried = "", loading = false)
        }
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
            AppSettingsStore.saveRecentSearches(recent)
            search.value = search.value.copy(lastQueried = q, loading = false, result = GlobalSearchResult(), searched = false)
            if (offlineActive.value || AppSettingsStore.state.value.offlineMode) return@launch
            search.value = search.value.copy(loading = true)
            try {
                val res = Sources.globalSearch(q)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (offlineActive.value || AppSettingsStore.state.value.offlineMode) {
                    search.value = search.value.copy(loading = false)
                    return@launch
                }
                search.value = search.value.copy(loading = false, result = res, searched = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                search.value = search.value.copy(
                    loading = false,
                    searched = true,
                    result = GlobalSearchResult(errors = mapOf(Source.YANDEX to (e.message ?: appText(R.string.msg_search_failed))))
                )
            }
        }
    }

    fun clearSearchHistory(onSaved: () -> Unit) = AppSettingsStore.clearRecentSearches(onSaved)

    internal fun loadWaveTuning(force: Boolean = false) {
        if (offlineActive.value || AppSettingsStore.state.value.offlineMode) return
        if (!Sources.yandex.isConnected()) {
            waveTuning.value = WaveTuningState()
            return
        }
        if (!force && waveTuning.value.tuning != null) return
        tuningJob?.cancel()
        val expected = Sources.yandex.getAccount()
        tuningJob = viewModelScope.launch {
            waveTuning.value = waveTuning.value.copy(loading = true, error = null)
            try {
                val tuning = Sources.yandex.waveTuning()
                waveTuning.value = WaveTuningState(tuning = tuning, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredError) {
                Sources.markExpired(Source.YANDEX, expected)
                waveTuning.value = WaveTuningState()
            } catch (e: Exception) {
                waveTuning.value = waveTuning.value.copy(
                    loading = false,
                    error = e.message ?: appText(R.string.msg_couldn_t_load_my_wave_settings)
                )
            }
        }
    }

    internal fun updateWaveTuning(key: String, value: String, onSaved: () -> Unit = {}) {
        val current = waveTuning.value.tuning ?: return
        val expected = Sources.yandex.getAccount()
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
                        error = appText(R.string.msg_yandex_rejected_the_radio_setting)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredError) {
                Sources.markExpired(Source.YANDEX, expected)
                waveTuning.value = WaveTuningState()
            } catch (e: Exception) {
                waveTuning.value = waveTuning.value.copy(
                    tuning = current,
                    saving = false,
                    error = e.message ?: appText(R.string.msg_couldn_t_save_settings)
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
            onDone(Result.failure(IllegalStateException(appText(R.string.msg_this_local_file_is_already_on))))
            return
        }
        val src = Sources.source(service)
        val account = src.getAccount()
        if (!src.isConnected() || account?.libraryOwner == null) {
            onDone(Result.failure(IllegalStateException(appText(R.string.msg_check_your_sign_in, service.label))))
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
                        appText(R.string.msg_favorites_changed_or_are_still_loading)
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
                if (e is SessionExpiredError) Sources.markExpired(service, account)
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

    private fun bump(service: Source, force: Boolean, proposal: DropProposal?) {
        val flow = triggers.getValue(service)
        flow.value = SyncTrigger(flow.value.seq + 1, force = force, proposal = proposal)
    }

    init {
        AppSettingsStore.init(app)
        Sources.init(app)
        NetworkMonitor.init(app)
        DownloadManager.init(app)
        LocalAudioManager.init(app)
        LyricsRepository.init(app)
        // Recreate notices in the selected language without fetching or writing a library.
        viewModelScope.launch {
            snapshotFlow { AppStrings.locale }.collect { publish() }
        }
        viewModelScope.launch {
            duetPlaylists.collect { publishPlaylists() }
        }
        viewModelScope.launch {
            offlineActive.collect { offline ->
                if (offline) {
                    searchJob?.cancel()
                    search.value = search.value.copy(loading = false, result = GlobalSearchResult(), searched = false)
                }
            }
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
                .combine(offlineActive) { _, offline -> offline }
                .collect { offline ->
                    loadPlaylists(force = false)
                    tuningJob?.cancel()
                    if (!offline && Sources.yandex.isConnected()) {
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
                .combine(offlineActive) { request, offline -> request to offline }
                .collectLatest { (request, offline) ->
                    val (conn, trigger) = request
                    // Replayed triggers never grant consent to a new connection.
                    val (connected, owner) = conn
                    val approved = trigger.proposal?.takeIf {
                        connected && it.owner == owner && it === live[service]?.part?.proposal
                    }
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
                    val expected = source.getAccount()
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
                                approved = approved,
                                cacheOnly = offline || AppSettingsStore.state.value.offlineMode,
                                fetch = { known ->
                                    if (!active()) throw CancellationException("Account changed")
                                    if (AppSettingsStore.state.value.offlineMode) throw CancellationException("Offline")
                                    val result = source.likedTracks(known, force = trigger.force)
                                    if (!active()) throw CancellationException("Account changed")
                                    result
                                },
                                show = { part ->
                                    if (!active()) return@refresh
                                    if (part.issue == LibraryIssue.AUTH_EXPIRED) {
                                        Sources.markExpired(service, expected)
                                        return@refresh
                                    }
                                    live[service] = Loaded(ownerKey, part)
                                    if (!offline && part.issue == null) lastSyncedAtMs[service] = System.currentTimeMillis()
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
                    appText(R.string.msg_no_offline_music_yet_download_tracks)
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
                LibraryIssue.NETWORK -> if (part.tracks.isEmpty()) appText(R.string.msg_couldn_t_load_favorites)
                    else appText(R.string.msg_no_update_showing_saved_copy)
                LibraryIssue.INCOMPLETE -> appText(R.string.msg_only_part_of_the_list_was)
                LibraryIssue.MASS_DROP -> {
                    massDrops.add(service)
                    appText(R.string.msg_library_drop, part.tracks.size, part.proposal?.after?.size)
                }
                LibraryIssue.STORAGE -> appText(R.string.msg_local_database_error_saved_copy_may)
                LibraryIssue.NO_OWNER -> appText(R.string.msg_unknown_account_list_not_saved)
                LibraryIssue.AUTH_EXPIRED -> appText(R.string.msg_session_expired_sign_in_again)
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
            message = appText(R.string.msg_connect_an_account_in_settings_accounts).takeIf { showConnectHint },
            warnings = warnings,
            syncing = syncing.isNotEmpty() || LocalAudioManager.state.value.scanning,
            syncingServices = syncing.toSet(),
            lastSyncedAt = lastSyncedAtMs.toMap(),
            vkCopies = vkCopies,
            massDropServices = massDrops
        )
    }
}
