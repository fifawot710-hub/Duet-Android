package app.duet.mobile.sources

import app.duet.mobile.appText
import app.duet.mobile.R

import android.content.Context
import app.duet.mobile.core.CollectionDetail
import app.duet.mobile.core.GlobalSearchResult
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveFeedbackEvent
import app.duet.mobile.core.WaveTuning
import app.duet.mobile.core.weave
import app.duet.mobile.database.FetchedLibrary
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.diagnostics.DiagnosticsLog
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.playback.LoudnessCatalog
import app.duet.mobile.playback.TrackRescueRegistry
import app.duet.mobile.playback.pickTwinTrack
import app.duet.mobile.security.AccountHintStore
import app.duet.mobile.settings.AppSettingsStore
import kotlinx.coroutines.flow.first
import app.duet.mobile.security.AndroidSessionKey
import app.duet.mobile.security.Secrets
import app.duet.mobile.security.SessionUpgrade
import app.duet.mobile.security.StorageFailure
import app.duet.mobile.security.VkDislikedStore
import app.duet.mobile.security.clearEmbeddedSession
import app.duet.mobile.sources.vk.VkCookies
import app.duet.mobile.sources.vk.VkSource
import app.duet.mobile.sources.vk.getAuthCookies
import app.duet.mobile.sources.yandex.UncensorCatalog
import app.duet.mobile.sources.yandex.YandexSource
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Raised when a session is gone, so the UI can prompt to reconnect. */
internal class SessionExpiredError(val service: Source, val status: Int? = null) : IOException(appText(R.string.msg_session_expired_sign_in_again_698))

internal data class Account(
    val displayName: String,
    val avatarUrl: String?,
    val libraryOwner: LibraryOwner?,
    val hasPlus: Boolean? = null
)

/** Per-service connection state, as shown on the Services screen. */
internal data class Connection(val service: Source, val connected: Boolean, val account: Account?, val error: String?)

internal data class UncensorStatus(
    val enabled: Boolean = true,
    val url: String = UncensorCatalog.DEFAULT_INDEX_URL,
    val trackCount: Int = 0,
    val lastCheckedMs: Long = 0L,
    val refreshing: Boolean = false,
    val lastError: String? = null
)

/**
 * One music service, behind an interface the screens never look past. Both
 * sources authorize by having the user sign in on the service's own site, then
 * talk to the same endpoints that service's web client uses.
 */
internal interface MusicSource {
    val id: Source

    /** True once a stored session has been restored or a sign-in completed. */
    fun isConnected(): Boolean
    /** Opens the service's own sign-in window; resolves when a session is held. */
    suspend fun connect(): Account
    /** Forgets the session and clears the service's cookies. */
    suspend fun disconnect()
    /** Re-attach to a stored session on startup; null when it has expired. */
    suspend fun restore(): Account?
    /** Confirm a locally-restored session online; throws SessionExpiredError on auth refusal. */
    suspend fun verifySession(): Boolean = false
    /** Drop live in-memory session after explicit auth expiration (keeps disk record for re-login). */
    fun invalidateSession() {}
    fun getAccount(): Account?

    /** The whole liked library of the signed-in account. */
    suspend fun likedTracks(known: List<Track> = emptyList(), force: Boolean = false): FetchedLibrary
    suspend fun playlists(force: Boolean = false): List<PlaylistItem> = emptyList()
    suspend fun playlistTracks(nativeId: String): List<Track> = emptyList()
    suspend fun albumTracks(nativeId: String): List<Track> = emptyList()
    suspend fun artistTracks(nativeId: String): List<Track> = emptyList()
    suspend fun search(query: String): GlobalSearchResult = GlobalSearchResult()
    suspend fun setLiked(track: Track, liked: Boolean, existingCopy: Track? = null): Track = track
    suspend fun dislike(track: Track, existingCopy: Track? = null) {}
    suspend fun wave(afterNativeId: String? = null): List<Track> = emptyList()
    suspend fun trackWave(seedNativeId: String, afterNativeId: String? = null): List<Track> = emptyList()
    suspend fun lyrics(nativeId: String): TrackLyrics? = null
    suspend fun waveTuning(): WaveTuning? = null
    suspend fun setWaveTuning(changes: Map<String, String>): Boolean = false
    suspend fun waveFeedback(event: WaveFeedbackEvent, trackId: String? = null, playedSeconds: Int? = null) {}
    /**
     * A playable url for a track. Both services hand out short-lived links, so
     * this is called at play time and never cached in the catalogue. Blocking.
     */
    fun streamUrl(nativeId: String): String
}

/** What a sign-in window hands back. */
internal sealed class SignedIn {
    /** The service redirected with an access token. */
    class Token(val value: String) : SignedIn()
    /** The service's web session is in place. */
    class Cookies(val value: VkCookies) : SignedIn()
}

/** A sign-in window waiting for the UI to show it; `done` settles when the page has answered. */
internal class SignIn(val service: Source) {
    val done = CompletableDeferred<SignedIn?>()
    val released = CompletableDeferred<Unit>()
}

/**
 * Both services behind one catalogue. A service that is disconnected or
 * failing contributes nothing rather than failing the whole screen.
 */
internal object Sources {
    /** Owns sign-ins and library walks, so they outlive the screen that asked for them. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var yandex: YandexSource
        private set
    lateinit var vk: VkSource
        private set
    lateinit var uncensor: UncensorCatalog
        private set
    lateinit var loudness: LoudnessCatalog
        private set
    private lateinit var vkDisliked: VkDislikedStore
    private lateinit var upgrade: SessionUpgrade
    private lateinit var legacy: File
    val busy = MutableStateFlow(true)
    val initialized = MutableStateFlow(false)
    val disconnected = MutableSharedFlow<Source>(extraBufferCapacity = 4)
    val storageWarning = MutableStateFlow<String?>(null)
    val vkDislikedCount = MutableStateFlow(0)
    val uncensorStatus = MutableStateFlow(UncensorStatus())
    private var ready = false

    private val order = listOf(Source.YANDEX, Source.VK)

    /** Last error per service, surfaced on the Services screen. */
    private val errors = HashMap<Source, String?>()

    val connections = MutableStateFlow(order.map { Connection(it, false, null, null) })

    /** The sign-in window the UI has to show; null while none is waiting. */
    val signing = MutableStateFlow<SignIn?>(null)

    /** Called from whichever of the screens or the player starts first. */
    fun init(context: Context) {
        if (::yandex.isInitialized) return
        val app = context.applicationContext
        val directory = app.noBackupFilesDir
        legacy = File(app.filesDir, "secrets.json")
        val yaFile = Secrets(directory, Source.YANDEX, AndroidSessionKey(Source.YANDEX))
        val vkFile = Secrets(directory, Source.VK, AndroidSessionKey(Source.VK))
        uncensor = UncensorCatalog(app.cacheDir)
        loudness = LoudnessCatalog(app.cacheDir)
        vkDisliked = VkDislikedStore(directory)
        yandex = YandexSource(yaFile, AccountHintStore(directory, Source.YANDEX), uncensor, loudness)
        vk = VkSource(vkFile, AccountHintStore(directory, Source.VK), vkDisliked)
        upgrade = SessionUpgrade(directory, legacy, yaFile, vkFile)
        scope.launch { prepare() }
        scope.launch(Dispatchers.IO) { loudness.loadFromDisk() }
        refreshUncensorNow(force = false)
        refreshVkDislikedCount()
    }

    fun applyUncensorSettings(enabled: Boolean, url: String) {
        if (!::uncensor.isInitialized) return
        uncensor.enabled = enabled
        val urlChanged = uncensor.setSourceUrl(url)
        publishUncensorStatus(refreshing = false)
        if (enabled && (urlChanged || uncensor.size() == 0)) {
            refreshUncensorNow(force = urlChanged)
        }
    }

    fun refreshUncensorNow(force: Boolean = true) {
        if (!::uncensor.isInitialized) return
        scope.launch(Dispatchers.IO) {
            AppSettingsStore.loaded.first { it }
            if (AppSettingsStore.state.value.offlineMode) return@launch
            publishUncensorStatus(refreshing = true)
            uncensor.loadAndRefreshIfStale(force = force)
            publishUncensorStatus(refreshing = false)
        }
    }

    private fun publishUncensorStatus(refreshing: Boolean) {
        if (!::uncensor.isInitialized) return
        uncensorStatus.value = UncensorStatus(
            enabled = uncensor.enabled,
            url = uncensor.currentIndexUrl(),
            trackCount = uncensor.size(),
            lastCheckedMs = uncensor.lastCheckedMs,
            refreshing = refreshing,
            lastError = uncensor.lastError
        )
    }

    fun refreshVkDislikedCount() {
        if (!::vkDisliked.isInitialized) return
        scope.launch(Dispatchers.IO) {
            vkDislikedCount.value = vkDisliked.count()
        }
    }

    fun clearVkDisliked(onDone: (Boolean) -> Unit) {
        scope.launch {
            val ok = ::vkDisliked.isInitialized && withContext(Dispatchers.IO) { vkDisliked.clear() }
            if (ok) vkDislikedCount.value = 0
            onDone(ok)
        }
    }

    fun source(service: Source): MusicSource = if (service == Source.YANDEX) yandex else vk

    // Manipulate WebView on Main. Never erase the old jar until both migrations commit.
    private suspend fun prepare() {
        busy.value = true
        try {
            if (!ready) {
                val needsImport = withContext(Dispatchers.IO) { upgrade.pending() }
                val previous = if (needsImport) getAuthCookies() else null
                withContext(Dispatchers.IO) {
                    upgrade.migrate(
                        oldYandex = {
                            if (java.nio.file.Files.notExists(legacy.toPath())) null else {
                                val data = JSONObject(legacy.readText())
                                if (data.has("yandex.token")) data.getString("yandex.token") else null
                            }
                        },
                        oldVk = { previous?.let { listOf(it.p, it.remixsid) } }
                    )
                }
            }
            clearBrowser()
            if (!ready) {
                AppSettingsStore.loaded.first { it }
                restoreSources()
                ready = true
                initialized.value = true
                if (!AppSettingsStore.state.value.offlineMode) scope.launch { verifyConnectedSessions() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (storageWarning.value == null) storageWarning.value =
                appText(R.string.msg_your_previous_sign_in_is_not)
        } finally {
            busy.value = false
        }
    }

    private suspend fun clearBrowser() {
        try {
            clearEmbeddedSession()
            storageWarning.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            storageWarning.value = appText(R.string.msg_couldn_t_confirm_browser_cleanup_try)
            throw StorageFailure()
        }
    }

    fun retryPreparation() {
        if (!busy.value) scope.launch { prepare() }
    }

    fun connect(service: Source) = change(service, true)
    fun disconnect(service: Source) = change(service, false)

    // One sign-in window / cookie jar per process. Never overlap restore, connect and logout.
    private fun change(service: Source, connecting: Boolean) {
        if (busy.value || !ready || (connecting && storageWarning.value != null)) return
        busy.value = true
        scope.launch {
            try {
                if (connecting) source(service).connect() else {
                    source(service).disconnect()
                    disconnected.tryEmit(service)
                }
                errors[service] = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: StorageFailure) {
                errors[service] = if (connecting) appText(R.string.msg_sign_in_not_saved_check_free)
                    else appText(R.string.msg_couldn_t_confirm_removal_try_signing)
            } catch (_: Exception) {
                errors[service] = if (connecting) appText(R.string.msg_sign_in_canceled_or_not_confirmed) else appText(R.string.msg_sign_out_failed)
            } finally {
                notifyConnections()
                try {
                    clearBrowser()
                } catch (_: StorageFailure) {
                    // Visible in storageWarning.
                } finally {
                    busy.value = false
                }
            }
        }
    }

    /** Called by the player at play time; links are short-lived by design. */
    fun resolveStream(service: Source, nativeId: String): String {
        val source = source(service)
        if (!source.isConnected()) throw IOException(appText(R.string.msg_not_connected_705, service.label))
        return source.streamUrl(nativeId)
    }

    /**
     * Find an exact twin of [track] in [targetService] (±5s duration match).
     * Never throws; returns null when disconnected or not found.
     */
    suspend fun findTwinInService(track: Track, targetService: Source): Track? {
        val target = source(targetService)
        if (!target.isConnected()) return null
        val query = "${track.artist} ${track.title}".trim()
        if (query.isEmpty()) return null
        return try {
            val res = target.search(query)
            pickTwinTrack(track.title, track.artist, track.duration, res.tracks)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Find an exact twin in the opposite connected service (for manual tap on unavailable track). */
    suspend fun findTwinInOtherService(track: Track): Track? {
        if (!track.source.isOnlineService) return null
        val other = if (track.source == Source.YANDEX) Source.VK else Source.YANDEX
        return findTwinInService(track, other)
    }

    /**
     * Blocking fallback invoked on Media3 loader thread when primary stream fails and
     * `autoRescueUnavailable` is enabled. Looks up an exact twin (±5s) in the other connected service.
     */
    fun resolveRescueStreamBlocking(
        mediaKey: String,
        originalService: Source,
        title: String,
        artist: String,
        durationMs: Long
    ): String? {
        val other = if (originalService == Source.YANDEX) Source.VK else Source.YANDEX
        val otherSource = source(other)
        if (!otherSource.isConnected()) return null

        // Reuse cached twin if we already found one for this mediaKey.
        TrackRescueRegistry.twinFor(mediaKey)?.takeIf { it.source == other }?.let { cachedTwin ->
            return runCatching { otherSource.streamUrl(cachedTwin.id) }.getOrNull()
        }

        if (TrackRescueRegistry.isRecentMiss(mediaKey)) return null
        val query = "$artist $title".trim()
        if (query.isEmpty()) return null

        val twin = runCatching {
            kotlinx.coroutines.runBlocking {
                val found = otherSource.search(query)
                pickTwinTrack(title, artist, durationMs, found.tracks)
            }
        }.getOrNull()

        if (twin == null) {
            TrackRescueRegistry.recordMiss(mediaKey)
            return null
        }

        val url = runCatching { otherSource.streamUrl(twin.id) }.getOrNull()
        if (url != null) {
            TrackRescueRegistry.recordRescued(mediaKey, twin)
            DiagnosticsLog.record("RESCUE", "Rescued ${originalService.name}->${other.name}")
        } else {
            TrackRescueRegistry.recordMiss(mediaKey)
        }
        return url
    }

    /** Search across all connected services in parallel, keeping results if one service fails. */
    suspend fun globalSearch(query: String): GlobalSearchResult = coroutineScope {
        val clean = query.trim()
        if (clean.isEmpty() || AppSettingsStore.state.value.offlineMode) return@coroutineScope GlobalSearchResult()
        val tasks = order.map { service ->
            service to async {
                val src = source(service)
                if (!src.isConnected() || AppSettingsStore.state.value.offlineMode) return@async null
                val expected = src.getAccount() ?: return@async null
                try {
                    val result = src.search(clean)
                    if (src.getAccount()?.libraryOwner != expected.libraryOwner) return@async null
                    Result.success(result)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SessionExpiredError) {
                    markExpired(service, expected)
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }
        val byService = HashMap<Source, GlobalSearchResult>()
        val searchErrors = linkedMapOf<Source, String>()
        for ((service, deferred) in tasks) {
            val outcome = deferred.await() ?: continue
            outcome.onSuccess { byService[service] = it }
            outcome.onFailure { err ->
                searchErrors[service] = err.message ?: appText(R.string.msg_search_failed_on, service.label)
            }
        }
        val ya = byService[Source.YANDEX] ?: GlobalSearchResult()
        val vkRes = byService[Source.VK] ?: GlobalSearchResult()
        GlobalSearchResult(
            tracks = weave(ya.tracks, vkRes.tracks),
            playlists = weave(ya.playlists, vkRes.playlists),
            albums = weave(ya.albums, vkRes.albums),
            artists = weave(ya.artists, vkRes.artists),
            errors = searchErrors
        )
    }

    suspend fun loadDetailTracks(detail: CollectionDetail): List<Track> {
        val src = source(detail.source)
        val expected = src.getAccount()
        if (!src.isConnected()) throw IOException(appText(R.string.msg_not_connected_705, detail.source.label))
        return try {
            when (detail) {
                is CollectionDetail.Playlist -> src.playlistTracks(detail.item.id)
                is CollectionDetail.Album -> src.albumTracks(detail.item.id)
                is CollectionDetail.Artist -> src.artistTracks(detail.item.id)
            }
        } catch (e: SessionExpiredError) {
            markExpired(detail.source, expected)
            throw e
        }
    }

    /** Open the service's sign-in window and wait for its answer; null when the user closed it. */
    suspend fun signIn(service: Source): SignedIn? {
        val window = SignIn(service)
        if (!signing.compareAndSet(null, window)) return null
        return try {
            kotlinx.coroutines.withTimeoutOrNull(15 * 60_000L) { window.done.await() }
        } finally {
            window.done.complete(null)
            signing.compareAndSet(window, null)
            kotlinx.coroutines.withTimeoutOrNull(5000L) { window.released.await() }
        }
    }

    fun markExpired(service: Source, expected: Account?) {
        if (expected == null || source(service).getAccount() !== expected || !source(service).isConnected()) return
        source(service).invalidateSession()
        errors[service] = appText(R.string.msg_session_expired_sign_in_again_698)
        notifyConnections()
    }

    /** Background online check of locally-restored sessions without blocking initial UI/Room load. */
    private suspend fun verifyConnectedSessions() {
        coroutineScope {
            order.map { service ->
                async {
                    val expected = source(service).getAccount() ?: return@async
                    try {
                        if (source(service).verifySession()) notifyConnections()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: SessionExpiredError) {
                        markExpired(service, expected)
                    } catch (_: Exception) {
                        // Temporary network/server outage: keep local session & Room library available.
                    }
                }
            }.awaitAll()
        }
    }

    /** Re-attach stored sessions at startup, in parallel and without failing. */
    private suspend fun restoreSources() {
        coroutineScope {
            order.map { service ->
                async {
                    try {
                        source(service).restore()
                        errors[service] = null
                    } catch (_: SessionExpiredError) {
                        errors[service] = appText(R.string.msg_session_expired_sign_in_again_698)
                    } catch (_: PendingIdentity) {
                        errors[service] = appText(R.string.session_upgrade_online)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errors[service] = appText(R.string.msg_couldn_t_read_saved_sign_in)
                    }
                }
            }.awaitAll()
        }
        notifyConnections()
    }

    /** Re-read the connections for every screen that shows them. */
    private fun notifyConnections() {
        connections.value = order.map { Connection(it, source(it).isConnected(), source(it).getAccount(), errors[it]) }
    }
}

internal class PendingIdentity : Exception()
