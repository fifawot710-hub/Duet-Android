package app.duet.mobile.sources.yandex

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.GlobalSearchResult
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveFeedbackEvent
import app.duet.mobile.core.WaveTuning
import app.duet.mobile.database.FetchedLibrary
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.playback.LoudnessCatalog
import app.duet.mobile.playback.TrackLoudness
import app.duet.mobile.security.AccountHint
import app.duet.mobile.security.AccountHintStore
import app.duet.mobile.security.Secrets
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.sources.Account
import app.duet.mobile.sources.MusicSource
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.SignedIn
import app.duet.mobile.sources.Sources
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** How long the cached library stays good before it is read again. */
private const val LIKED_TTL_MS = 5 * 60 * 1000L
private const val LISTS_TTL_MS = 10 * 60 * 1000L

/** Яндекс.Музыка as a catalogue source. */
internal class YandexSource(
    private val secrets: Secrets,
    private val hints: AccountHintStore,
    private val uncensor: UncensorCatalog? = null,
    private val loudness: LoudnessCatalog? = null
) : MusicSource {
    override val id = Source.YANDEX

    @Volatile private var api: YandexApi? = null
    @Volatile private var uid: String? = null
    private var account: Account? = null

    /** The whole library, so opening a screen does not re-read it: when it was read, and the tracks. */
    private var liked: Pair<Long, List<Track>>? = null
    private var lastRevision: Long? = null
    private var cachedPlaylists: Pair<Long, List<PlaylistItem>>? = null
    @Volatile private var waveBatchId: String? = null
    @Volatile private var waveStationId: String = "user:onyourwave"
    /** A read already under way; a second caller waits on it instead of starting its own. */
    @Volatile private var likedInFlight: Deferred<FetchedLibrary>? = null

    override fun isConnected() = api != null && uid != null

    override suspend fun restore(): Account? {
        val session = withContext(Dispatchers.IO) { secrets.readSession() } ?: return null
        val hint = session.owner
        val token = session.values.single()
        if (hint != null) {
            api = YandexApi(token)
            uid = hint.accountId
            val restored = Account(hint.displayName, null, LibraryOwner.from(id, hint.accountId))
            account = restored
            return restored
        }
        if (app.duet.mobile.settings.AppSettingsStore.state.value.offlineMode) throw app.duet.mobile.sources.PendingIdentity()
        return try {
            adopt(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionExpiredError) {
            throw e
        } catch (e: app.duet.mobile.security.StorageFailure) {
            throw e
        } catch (_: Exception) {
            throw app.duet.mobile.sources.PendingIdentity()
        }
    }

    override suspend fun verifySession(): Boolean {
        val currentApi = api ?: return false
        val status = withContext(Dispatchers.IO) { currentApi.accountStatus() }
        if (api !== currentApi) return false
        if (uid != status.uid) throw SessionExpiredError(Source.YANDEX)
        val updated = Account(status.displayName, status.avatarUrl, LibraryOwner.from(id, status.uid), status.hasPlus)
        val changed = uid != status.uid || account != updated
        if (api !== currentApi) return false
        uid = status.uid
        if (changed) account = updated
        return changed
    }

    override fun invalidateSession() {
        likedInFlight?.cancel()
        likedInFlight = null
        api = null
        uid = null
        liked = null
        lastRevision = null
        cachedPlaylists = null
        waveBatchId = null
        waveStationId = "user:onyourwave"
        account = null
    }

    override suspend fun connect(): Account {
        val signedIn = Sources.signIn(Source.YANDEX) ?: throw IOException(appText(R.string.msg_sign_in_canceled))
        val token = (signedIn as? SignedIn.Token)?.value ?: throw IOException(appText(R.string.msg_sign_in_canceled))
        return adopt(token)
    }

    override suspend fun disconnect() {
        invalidateSession()
        withContext(Dispatchers.IO) {
            secrets.clear()
            hints.clear()
        }
    }

    override fun getAccount(): Account? = account

    /**
     * The whole library, cached: Home and the Liked tab ask for it separately,
     * and a couple of thousand tracks is two round trips — without this, every
     * visit to either screen paid for them again.
     */
    override suspend fun likedTracks(known: List<Track>, force: Boolean): FetchedLibrary {
        val current = require()
        val cached = liked
        if (!force && cached != null && System.currentTimeMillis() - cached.first < LIKED_TTL_MS) {
            return FetchedLibrary(cached.second)
        }
        if (!force) likedInFlight?.let { return it.await() }

        val baseline = cached?.second ?: known
        val read = Sources.scope.async {
            // Do not turn a failed refresh into a successful stale result.
            val synced = syncYandexLibrary(
                known = baseline,
                lastRevision = lastRevision,
                force = force,
                fetchRefs = { withContext(Dispatchers.IO) { current.first.likedTrackRefs(current.second) } },
                hydrate = { missing -> current.first.tracks(missing).map { toDomain(it) } }
            )
            if (synced.library.complete && api === current.first) {
                liked = System.currentTimeMillis() to synced.library.tracks
                lastRevision = synced.revision
                withContext(Dispatchers.IO) { loudness?.flushIfDirty() }
            }
            synced.library
        }
        likedInFlight = read
        read.invokeOnCompletion { if (likedInFlight === read) likedInFlight = null }
        return read.await()
    }

    override suspend fun playlists(force: Boolean): List<PlaylistItem> {
        val (currentApi, currentUid) = require()
        val cached = cachedPlaylists
        if (!force && cached != null && System.currentTimeMillis() - cached.first < LISTS_TTL_MS) {
            return cached.second
        }
        val fresh = withContext(Dispatchers.IO) { currentApi.playlists(currentUid) }
        if (api === currentApi) cachedPlaylists = System.currentTimeMillis() to fresh
        return fresh
    }

    override suspend fun playlistTracks(nativeId: String): List<Track> {
        val (currentApi, currentUid) = require()
        val owner = nativeId.substringBefore(':', currentUid)
        val kind = nativeId.substringAfter(':', nativeId)
        return withContext(Dispatchers.IO) { currentApi.playlistTracks(owner, kind) }.map(::toDomain)
    }

    override suspend fun albumTracks(nativeId: String): List<Track> {
        val (currentApi, _) = require()
        return withContext(Dispatchers.IO) { currentApi.albumTracks(nativeId) }.map(::toDomain)
    }

    override suspend fun artistTracks(nativeId: String): List<Track> {
        val (currentApi, _) = require()
        return withContext(Dispatchers.IO) { currentApi.artistTracks(nativeId) }.map(::toDomain)
    }

    override suspend fun search(query: String): GlobalSearchResult {
        val (currentApi, _) = require()
        val raw = withContext(Dispatchers.IO) { currentApi.search(query) }
        return GlobalSearchResult(
            tracks = raw.tracks.map(::toDomain),
            playlists = raw.playlists,
            albums = raw.albums,
            artists = raw.artists
        )
    }

    override suspend fun setLiked(track: Track, liked: Boolean, existingCopy: Track?): Track {
        val (currentApi, currentUid) = require()
        val target = if (liked) track else (existingCopy ?: track)
        withContext(Dispatchers.IO) { currentApi.setLiked(currentUid, target.id, liked) }
        checkSession(currentApi, currentUid)
        patchLikedCache(target, liked)
        return target
    }

    override suspend fun dislike(track: Track, existingCopy: Track?) {
        val (currentApi, currentUid) = require()
        withContext(Dispatchers.IO) { currentApi.dislike(currentUid, track.id) }
        checkSession(currentApi, currentUid)
        if (existingCopy != null) {
            withContext(Dispatchers.IO) { currentApi.setLiked(currentUid, existingCopy.id, false) }
            checkSession(currentApi, currentUid)
        }
        patchLikedCache(existingCopy ?: track, false)
    }

    private fun checkSession(currentApi: YandexApi, currentUid: String) {
        if (api !== currentApi || uid != currentUid) throw CancellationException("Account changed")
    }

    override suspend fun wave(afterNativeId: String?): List<Track> {
        val (currentApi, _) = require()
        val batch = withContext(Dispatchers.IO) { currentApi.wave(afterNativeId) }
        waveStationId = "user:onyourwave"
        waveBatchId = batch.batchId
        return batch.tracks.map(::toDomain)
    }

    override suspend fun trackWave(seedNativeId: String, afterNativeId: String?): List<Track> {
        val (currentApi, _) = require()
        val batch = withContext(Dispatchers.IO) { currentApi.trackWave(seedNativeId, afterNativeId) }
        waveStationId = "track:$seedNativeId"
        waveBatchId = batch.batchId
        return batch.tracks.map(::toDomain)
    }

    override suspend fun lyrics(nativeId: String): TrackLyrics? {
        val currentApi = api ?: return null
        return withContext(Dispatchers.IO) { currentApi.lyrics(nativeId) }
    }

    override suspend fun waveTuning(): WaveTuning? {
        val (currentApi, _) = require()
        val raw = withContext(Dispatchers.IO) { currentApi.stationSettings() } ?: return null
        return buildYandexWaveTuning(raw.values, raw.allowed)
    }

    override suspend fun setWaveTuning(changes: Map<String, String>): Boolean {
        val (currentApi, _) = require()
        val raw = withContext(Dispatchers.IO) { currentApi.stationSettings() } ?: return false
        val merged = raw.values + changes
        return withContext(Dispatchers.IO) { currentApi.setStationSettings(merged) }
    }

    override suspend fun waveFeedback(event: WaveFeedbackEvent, trackId: String?, playedSeconds: Int?) {
        val currentApi = api ?: return
        val station = waveStationId
        withContext(Dispatchers.IO) {
            currentApi.rotorFeedback(waveBatchId, event.wire, trackId, playedSeconds, stationId = station)
        }
    }

    fun markUncensorFailed(trackId: String) {
        uncensor?.markFailed(trackId)
    }

    /** Fetch & cache EBU R128 loudness for a track if it wasn't hydrated yet (best-effort, non-fatal). */
    suspend fun ensureLoudness(trackId: String): TrackLoudness? {
        loudness?.get(trackId)?.let { return it }
        val currentApi = api ?: return null
        return runCatching {
            val hydrated = currentApi.tracks(listOf(trackId))
            hydrated.forEach { t -> t.r128?.let { loudness?.put(t.id, it) } }
            loudness?.flushIfDirty()
            loudness?.get(trackId)
        }.getOrNull()
    }

    override fun streamUrl(nativeId: String): String {
        uncensor?.urlFor(nativeId)?.let { return it }
        val targetKbps = AppSettingsStore.state.value.audioQuality.targetKbps
        return require().first.streamUrl(nativeId, preferredBitrateKbps = targetKbps)
    }

    private fun patchLikedCache(track: Track, isLiked: Boolean) {
        val cached = liked ?: return
        val without = cached.second.filterNot { it.id == track.id }
        val updated = if (isLiked) listOf(track) + without else without
        liked = System.currentTimeMillis() to updated
        lastRevision = null
    }

    /** Adopt a token: verify it and remember who it belongs to. */
    private suspend fun adopt(token: String): Account {
        val created = YandexApi(token)
        val status = withContext(Dispatchers.IO) { created.accountStatus() }
        withContext(Dispatchers.IO) {
            secrets.write(listOf(token), AccountHint(status.uid, status.displayName.ifBlank { status.uid }))
            hints.clear()
        }
        api = created
        uid = status.uid
        val adopted = Account(status.displayName, status.avatarUrl, LibraryOwner.from(id, status.uid), status.hasPlus)
        account = adopted
        return adopted
    }

    private fun require(): Pair<YandexApi, String> {
        val current = api ?: throw SessionExpiredError(Source.YANDEX)
        return current to (uid ?: throw SessionExpiredError(Source.YANDEX))
    }

    private fun toDomain(track: YandexTrack): Track {
        track.r128?.let { loudness?.put(track.id, it) }
        return Track(
            source = Source.YANDEX,
            id = track.id,
            title = track.title,
            artist = track.artists.joinToString(", "),
            duration = track.durationMs,
            albumId = track.albumId,
            available = track.available || (uncensor?.has(track.id) == true),
            coverUrl = track.coverUrl
        )
    }
}
