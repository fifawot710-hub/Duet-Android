package app.duet.mobile.sources.vk

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.AlbumItem
import app.duet.mobile.core.ArtistItem
import app.duet.mobile.core.GlobalSearchResult
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.asObject
import app.duet.mobile.core.encodeForm
import app.duet.mobile.core.objects
import app.duet.mobile.core.orEmpty
import app.duet.mobile.core.text
import app.duet.mobile.database.FetchedLibrary
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.lyrics.LyricsSource
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.security.AccountHint
import app.duet.mobile.security.AccountHintStore
import app.duet.mobile.security.Secrets
import app.duet.mobile.security.VkDislikedStore
import app.duet.mobile.sources.Account
import app.duet.mobile.sources.MusicSource
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.SignedIn
import app.duet.mobile.sources.Sources
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** How long the cached library stays good before it is walked again. */
private const val LIKED_TTL_MS = 5 * 60 * 1000L
private const val LISTS_TTL_MS = 10 * 60 * 1000L
private val VK_OWNER_ID = Regex("-?[0-9]+")
private val VK_AUDIO_ID = Regex("[0-9]+")

internal class VkSource(
    private val secrets: Secrets,
    private val hints: AccountHintStore,
    private val disliked: VkDislikedStore
) : MusicSource {
    override val id = Source.VK

    @Volatile private var client: VkClient? = null
    @Volatile private var accountId: String? = null
    private var account: Account? = null

    /** The whole library, so opening a screen does not re-walk 18 pages: when it was walked, and the tracks. */
    private var liked: Pair<Long, List<Track>>? = null
    private var cachedPlaylists: Pair<Long, List<PlaylistItem>>? = null
    @Volatile private var waveMixId: String? = null
    /** A walk already under way; a second caller waits on it instead of starting its own. */
    @Volatile private var likedInFlight: Deferred<FetchedLibrary>? = null
    /** Urls that came with a listing, so play time needs no second request. Read from the player's thread. */
    private val streamHints = boundedVkCache()
    /** Access keys for search/playlist/wave tracks so audio.getById can refresh expired links. */
    private val accessKeys = boundedVkCache()

    override fun isConnected() = client != null

    override suspend fun restore(): Account? {
        val session = withContext(Dispatchers.IO) { secrets.readSession() } ?: return null
        val hint = session.owner
        val saved = session.values
        if (hint != null) {
            client = VkClient(saved[0], saved[1])
            accountId = hint.accountId
            val restored = Account(hint.displayName, null, LibraryOwner.from(id, hint.accountId))
            account = restored
            return restored
        }
        if (app.duet.mobile.settings.AppSettingsStore.state.value.offlineMode) throw app.duet.mobile.sources.PendingIdentity()
        return try {
            adopt(VkCookies(saved[0], saved[1]))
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
        val currentClient = client ?: return false
        val user = withContext(Dispatchers.IO) {
            currentClient.request("users.get", encodeForm(mapOf("fields" to "photo_100")))
        }.optJSONArray("response").orEmpty().optJSONObject(0)
        if (client !== currentClient) return false
        val verifiedId = user?.text("id")?.ifEmpty { null } ?: return false
        val name = user.let { "${it.text("first_name")} ${it.text("last_name")}".trim() }.ifEmpty { appText(R.string.msg_vk_user) }
        if (verifiedId != accountId) throw SessionExpiredError(Source.VK)
        val updated = Account(name, user.text("photo_100").ifEmpty { null }, LibraryOwner.from(id, verifiedId))
        val changed = accountId != verifiedId || account != updated
        if (client !== currentClient) return false
        accountId = verifiedId
        if (changed) account = updated
        return changed
    }

    override fun invalidateSession() {
        likedInFlight?.cancel()
        likedInFlight = null
        client = null
        accountId = null
        account = null
        liked = null
        cachedPlaylists = null
        waveMixId = null
        streamHints.clear()
        accessKeys.clear()
    }

    override suspend fun connect(): Account {
        val result = Sources.signIn(Source.VK) as? SignedIn.Cookies ?: throw IOException(appText(R.string.msg_sign_in_canceled))
        return adopt(result.value)
    }

    override suspend fun disconnect() {
        invalidateSession()
        withContext(Dispatchers.IO) {
            secrets.clear()
            hints.clear()
            disliked.clear()
        }
        Sources.refreshVkDislikedCount()
    }

    override fun getAccount(): Account? = account

    /**
     * The audio tab's default section is VK's *home page* for music: it returns
     * a few dozen recent tracks however large the account is, which made the
     * library look truncated. audio.get on the account itself is the real
     * library, and it has to be walked a page at a time.
     */
    override suspend fun likedTracks(known: List<Track>, force: Boolean): FetchedLibrary {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val cached = liked
        if (!force && cached != null && System.currentTimeMillis() - cached.first < LIKED_TTL_MS) {
            return FetchedLibrary(cached.second)
        }
        if (!force) likedInFlight?.let { return it.await() }

        val walk = Sources.scope.async {
            // Collections retains the last successful list and reports a failed refresh.
            val base = mapOf("owner_id" to accountId.orEmpty())
            loadVkLibrary { offset ->
                withContext(Dispatchers.IO) { audioGetPage(current, base, offset) }
            }.also { if (it.complete && client === current) liked = System.currentTimeMillis() to it.tracks }
        }
        likedInFlight = walk
        walk.invokeOnCompletion { if (likedInFlight === walk) likedInFlight = null }
        return walk.await()
    }

    /**
     * Fetch user's playlists from both `audio.getPlaylists` (complete paginated list of own & saved playlists)
     * and `catalog.getAudio` (fallback/supplementary block), deduplicated by `owner_id_id`.
     */
    override suspend fun playlists(force: Boolean): List<PlaylistItem> {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val cached = cachedPlaylists
        if (!force && cached != null && System.currentTimeMillis() - cached.first < LISTS_TTL_MS) {
            return cached.second
        }
        val uid = accountId.orEmpty()
        val combined = linkedMapOf<String, PlaylistItem>()

        // Primary: audio.getPlaylists returns all created and saved playlists cleanly.
        val fromMethod = runCatching {
            withContext(Dispatchers.IO) {
                val out = mutableListOf<PlaylistItem>()
                var offset = 0
                for (page in 0 until 5) {
                    val params = buildMap {
                        if (uid.isNotEmpty()) put("owner_id", uid)
                        put("count", "100")
                        put("offset", offset.toString())
                    }
                    val resp = current.request("audio.getPlaylists", encodeForm(params))
                        .optJSONObject("response") ?: break
                    val items = resp.optJSONArray("items").orEmpty().objects()
                    for (raw in items) mapRawPlaylist(raw)?.let(out::add)
                    val total = resp.optInt("count", out.size)
                    offset += items.size
                    if (items.isEmpty() || offset >= total) break
                }
                out
            }
        }
        if (fromMethod.exceptionOrNull() is SessionExpiredError) throw fromMethod.exceptionOrNull()!!
        fromMethod.getOrNull()?.forEach { pl ->
            combined.putIfAbsent(playlistDedupeKey(pl.id), pl)
        }

        // Secondary: catalog.getAudio may include pinned/curated playlists and also caches waveMixId.
        val fromCatalog = runCatching {
            withContext(Dispatchers.IO) {
                val params = buildMap {
                    if (uid.isNotEmpty()) put("owner_id", uid)
                    put("need_blocks", "1")
                }
                val resp = current.request("catalog.getAudio", encodeForm(params))
                    .optJSONObject("response") ?: return@withContext emptyList<PlaylistItem>()
                extractWaveMixId(resp)?.let { waveMixId = it }
                resp.optJSONArray("playlists").orEmpty().objects().mapNotNull(::mapRawPlaylist)
            }
        }
        if (fromCatalog.exceptionOrNull() is SessionExpiredError) throw fromCatalog.exceptionOrNull()!!
        fromCatalog.getOrNull()?.forEach { pl ->
            combined.putIfAbsent(playlistDedupeKey(pl.id), pl)
        }

        if (combined.isEmpty() && fromMethod.isFailure && fromCatalog.isFailure) {
            throw (fromMethod.exceptionOrNull() ?: IOException(appText(R.string.msg_vk_couldn_t_load_playlists)))
        }

        val list = combined.values.toList()
        if (client === current) cachedPlaylists = System.currentTimeMillis() to list
        return list
    }

    override suspend fun playlistTracks(nativeId: String): List<Track> {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val parts = nativeId.split('_')
        val ownerId = parts.getOrElse(0) { "" }
        val playlistId = parts.getOrElse(1) { "" }
        val accessKey = parts.getOrElse(2) { "" }
        val base = buildMap {
            if (ownerId.isNotEmpty()) put("owner_id", ownerId)
            if (playlistId.isNotEmpty()) put("album_id", playlistId)
            if (accessKey.isNotEmpty()) put("access_key", accessKey)
        }
        return pagedCollection(current, "audio.get", base)
    }

    override suspend fun albumTracks(nativeId: String): List<Track> = playlistTracks(nativeId)

    override suspend fun artistTracks(nativeId: String): List<Track> {
        val current = client ?: throw SessionExpiredError(Source.VK)
        return pagedCollection(current, "audio.getAudiosByArtist", mapOf("artist_id" to nativeId))
    }

    override suspend fun search(query: String): GlobalSearchResult = coroutineScope {
        val current = client ?: throw SessionExpiredError(Source.VK)

        val tracksJob = async(Dispatchers.IO) {
            val resp = current.request("audio.search", encodeForm("q" to query, "count" to "50", "offset" to "0"))
                .optJSONObject("response")
            resp?.optJSONArray("items").orEmpty().objects().mapNotNull(::mapRawAudio)
        }
        val playlistsJob = async(Dispatchers.IO) {
            runCatching {
                val resp = current.request("audio.searchPlaylists", encodeForm("q" to query, "count" to "15"))
                    .optJSONObject("response")
                resp?.optJSONArray("items").orEmpty().objects().mapNotNull(::mapRawPlaylist)
            }.onFailure { if (it is SessionExpiredError) throw it }.getOrDefault(emptyList())
        }
        val albumsJob = async(Dispatchers.IO) {
            runCatching {
                val resp = current.request("audio.searchAlbums", encodeForm("q" to query, "count" to "15"))
                    .optJSONObject("response")
                resp?.optJSONArray("items").orEmpty().objects().mapNotNull(::mapRawAlbum)
            }.onFailure { if (it is SessionExpiredError) throw it }.getOrDefault(emptyList())
        }
        val artistsJob = async(Dispatchers.IO) {
            runCatching {
                val resp = current.request("audio.searchArtists", encodeForm("q" to query, "count" to "15"))
                    .optJSONObject("response")
                resp?.optJSONArray("items").orEmpty().objects().mapNotNull(::mapRawArtist)
            }.onFailure { if (it is SessionExpiredError) throw it }.getOrDefault(emptyList())
        }

        GlobalSearchResult(
            tracks = tracksJob.await(),
            playlists = playlistsJob.await(),
            albums = albumsJob.await(),
            artists = artistsJob.await()
        )
    }

    override suspend fun setLiked(track: Track, liked: Boolean, existingCopy: Track?): Track {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val owner = accountId ?: throw SessionExpiredError(Source.VK)
        fun checkSession() {
            if (client !== current || accountId != owner) throw CancellationException("Account changed")
        }
        if (liked) {
            val parts = track.id.split('_')
            val ownerId = parts.getOrElse(0) { "" }
            val audioId = parts.getOrElse(1) { "" }
            val params = buildMap {
                put("owner_id", ownerId)
                put("audio_id", audioId)
                accessKeys[track.id]?.let { put("access_key", it) }
            }
            val resp = withContext(Dispatchers.IO) {
                current.request("audio.add", encodeForm(params))
            }
            checkSession()
            val newId = parseVkAddResult(resp.opt("response"), owner)
                ?: throw IOException(appText(R.string.msg_vk_didn_t_confirm_adding_the))
            if (newId.substringBefore('_') != owner || newId.substringAfter('_').toLongOrNull()?.let { it > 0 } != true)
                throw IOException(appText(R.string.msg_vk_didn_t_confirm_the_added))
            val addedTrack = if (newId != track.id && VK_OWNER_ID.matches(newId.substringBefore('_')) && VK_AUDIO_ID.matches(newId.substringAfter('_'))) {
                streamHints[track.id]?.let { streamHints[newId] = it }
                track.copy(id = newId)
            } else track
            patchLikedCache(addedTrack, isLiked = true, dropId = track.id)
            return addedTrack
        } else {
            val target = existingCopy ?: track
            val parts = target.id.split('_')
            val ownerId = parts.getOrElse(0) { "" }
            val audioId = parts.getOrElse(1) { "" }
            val deleted = withContext(Dispatchers.IO) {
                current.request("audio.delete", encodeForm("owner_id" to ownerId, "audio_id" to audioId))
            }
            checkSession()
            if (!vkDeleteConfirmed(deleted.opt("response"))) throw IOException(appText(R.string.msg_vk_didn_t_confirm_removing_the))
            patchLikedCache(target, isLiked = false, dropId = track.id)
            return target
        }
    }

    override suspend fun dislike(track: Track, existingCopy: Track?) {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val owner = accountId
        if (existingCopy != null) setLiked(track, liked = false, existingCopy = existingCopy)
        withContext(Dispatchers.IO) {
            disliked.addAll(listOfNotNull(track.id, existingCopy?.id)) {
                client === current && accountId == owner
            }
        }
        Sources.refreshVkDislikedCount()
    }

    override suspend fun wave(afterNativeId: String?): List<Track> {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val mixId = waveMixId ?: withContext(Dispatchers.IO) {
            val params = buildMap {
                accountId?.takeIf { it.isNotEmpty() }?.let { put("owner_id", it) }
                put("need_blocks", "1")
            }
            val resp = current.request("catalog.getAudio", encodeForm(params)).optJSONObject("response")
            extractWaveMixId(resp)
        }?.also { waveMixId = it } ?: throw IOException(appText(R.string.msg_vk_radio_unavailable_for_this_account))

        val rawResponse = withContext(Dispatchers.IO) {
            current.request("audio.getStreamMixAudios", encodeForm("mix_id" to mixId, "count" to "30"))
                .opt("response")
        }
        val array = when (rawResponse) {
            is JSONArray -> rawResponse
            is JSONObject -> rawResponse.optJSONArray("items") ?: JSONArray()
            else -> throw IOException(appText(R.string.msg_vk_returned_no_radio_tracks))
        }
        val rejected = disliked.snapshot()
        return array.objects()
            .mapNotNull(::mapRawAudio)
            .filter { it.available && it.id !in rejected }
    }

    /** Track-seeded infinite radio for VK via `audio.getRecommendations`. */
    override suspend fun trackWave(seedNativeId: String, afterNativeId: String?): List<Track> {
        val current = client ?: throw SessionExpiredError(Source.VK)
        val target = afterNativeId?.takeIf { it.isNotBlank() } ?: seedNativeId
        val items = withContext(Dispatchers.IO) {
            current.request(
                "audio.getRecommendations",
                encodeForm("target_audio" to target, "count" to "25")
            ).optJSONObject("response")?.optJSONArray("items") ?: JSONArray()
        }
        val rejected = disliked.snapshot()
        return items.objects()
            .mapNotNull(::mapRawAudio)
            .filter { it.available && it.id !in rejected }
    }

    override suspend fun lyrics(nativeId: String): TrackLyrics? {
        val current = client ?: return null
        val parts = nativeId.split('_')
        if (parts.size < 2) return null
        val audioId = "${parts[0]}_${parts[1]}"
        return runCatching {
            withContext(Dispatchers.IO) {
                val resp = current.request("audio.getLyrics", encodeForm("audio_id" to audioId))
                    .optJSONObject("response")
                val lyricsObj = resp?.optJSONObject("lyrics")
                val textLines = lyricsObj?.optJSONArray("text")
                val text = if (textLines != null && textLines.length() > 0) {
                    buildString {
                        for (i in 0 until textLines.length()) {
                            val line = textLines.optString(i, "")
                            if (i > 0) append('\n')
                            append(line)
                        }
                    }.trim()
                } else {
                    resp?.optString("text", "")?.trim().orEmpty()
                }
                if (text.isNotEmpty()) TrackLyrics(text = text, lines = emptyList(), source = LyricsSource.VK)
                else null
            }
        }.getOrNull()
    }

    fun discardStreamHint(nativeId: String) {
        streamHints.remove(nativeId)
    }

    override fun streamUrl(nativeId: String): String {
        streamHints[nativeId]?.let {
            // If we don't have it or it's unavailable, request it explicitly.
            if (!it.contains("audio_api_unavailable")) return it
        }

        val current = client ?: throw SessionExpiredError(Source.VK)
        val parts = nativeId.split('_')
        val (ownerId, audioId) = List(2) { parts.getOrElse(it) { "" } }
        val accessHash = parts.getOrElse(2) { "" }.ifEmpty { accessKeys[nativeId].orEmpty() }
        val fullId = if (accessHash.isNotEmpty()) "${ownerId}_${audioId}_$accessHash" else "${ownerId}_$audioId"

        val url = current.request("audio.getById", encodeForm(mapOf("audios" to fullId)))
            .optJSONArray("response").orEmpty().optJSONObject(0)?.text("url")
        if (url.isNullOrEmpty() || url.contains("audio_api_unavailable")) {
            throw IOException(appText(R.string.msg_vk_couldn_t_get_track_url))
        }
        return url
    }

    // ---- internals ----

    private fun patchLikedCache(track: Track, isLiked: Boolean, dropId: String) {
        val cached = liked ?: return
        val without = cached.second.filterNot { it.id == track.id || it.id == dropId }
        val updated = if (isLiked) listOf(track) + without else without
        liked = System.currentTimeMillis() to updated
    }

    private suspend fun pagedCollection(
        api: VkClient,
        method: String,
        base: Map<String, String>
    ): List<Track> {
        return loadVkCollection { offset -> pageWithRetries(api, method, base, offset) }
    }

    private suspend fun pageWithRetries(
        api: VkClient,
        method: String,
        base: Map<String, String>,
        offset: Int
    ): VkAudioPage {
        var last: Throwable? = null
        for (attempt in 1..3) {
            try {
                return withContext(Dispatchers.IO) { audioGetPage(api, base, offset, method) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredError) {
                throw e
            } catch (e: Exception) {
                last = e
                if (attempt < 3) delay(350L * attempt)
            }
        }
        throw last ?: IOException(appText(R.string.msg_vk_returned_no_tracks))
    }

    /** Adopt the web session: a client on its cookies, and who it belongs to. */
    private suspend fun adopt(cookies: VkCookies): Account {
        val created = VkClient(cookies.p, cookies.remixsid)

        val user = withContext(Dispatchers.IO) {
            created.request("users.get", encodeForm(mapOf("fields" to "photo_100")))
        }.optJSONArray("response").orEmpty().optJSONObject(0)

        val idValue = user?.text("id")?.takeIf { it.isNotBlank() } ?: throw SessionExpiredError(Source.VK)
        val name = user.let { "${it.text("first_name")} ${it.text("last_name")}".trim() }.ifEmpty { appText(R.string.msg_vk_user) }
        withContext(Dispatchers.IO) {
            secrets.write(listOf(cookies.p, cookies.remixsid), AccountHint(idValue, name))
            hints.clear()
        }
        client = created
        accountId = idValue
        val adopted = Account(name, user.text("photo_100").ifEmpty { null },
            LibraryOwner.from(id, idValue))
        account = adopted
        return adopted
    }

    /**
     * Одна страница выдачи.
     *
     * Неудачный ответ — это ошибка, а не пустая страница.
     */
    private fun audioGetPage(
        api: VkClient,
        base: Map<String, String>,
        offset: Int,
        method: String = "audio.get"
    ): VkAudioPage {
        val params = encodeForm(base + mapOf("count" to VK_PAGE_SIZE.toString(), "offset" to offset.toString()))
        val response = api.request(method, params).optJSONObject("response").asObject()
        val items = response.getJSONArray("items")
        val count = response.optInt("count", items.length()).also { require(it >= 0) }
        val parsed = ArrayList<Track>(items.length())
        for (i in 0 until items.length()) {
            mapRawAudio(items.getJSONObject(i))?.let(parsed::add)
        }
        return VkAudioPage(parsed, count, items.length())
    }

    private fun mapRawAudio(a: JSONObject): Track? {
        val ownerId = a.text("owner_id")
        val audioId = a.text("id")
        if (!VK_OWNER_ID.matches(ownerId) || !VK_AUDIO_ID.matches(audioId)) return null
        val nativeId = "${ownerId}_${audioId}"
        val url = a.text("url")
        val available = url.isNotEmpty() && !url.contains("audio_api_unavailable")
        if (available) streamHints[nativeId] = url else streamHints.remove(nativeId)
        val accessKey = a.text("access_key")
        if (accessKey.isNotEmpty()) accessKeys[nativeId] = accessKey
        // VK only names the artist on some rows.
        val artists = a.optJSONArray("main_artists").orEmpty().objects().map { it.text("name") }.filter { it.isNotEmpty() }
            .ifEmpty { listOf(a.text("artist")).filter { it.isNotEmpty() } }
        val coverUrl = extractVkThumb(a.optJSONObject("album")?.opt("thumb"))
            ?: extractVkThumb(a.opt("thumb"))
        return Track(
            source = Source.VK,
            id = nativeId,
            title = a.text("title").ifEmpty { appText(R.string.msg_untitled) },
            artist = artists.joinToString(", "),
            duration = a.optLong("duration") * 1000L,
            albumId = null,
            available = available,
            coverUrl = coverUrl
        )
    }

    private fun mapRawPlaylist(raw: JSONObject): PlaylistItem? {
        val ownerId = raw.text("owner_id")
        val playlistId = raw.text("id")
        if (ownerId.isEmpty() || playlistId.isEmpty()) return null
        val accessKey = raw.text("access_key")
        val nativeId = "${ownerId}_${playlistId}_${accessKey}"
        val subtitle = raw.text("subtitle").ifEmpty { raw.text("description") }.ifEmpty { null }
        val cover = extractVkThumb(raw.opt("photo")) ?: extractVkThumb(raw.opt("thumbs"))
        return PlaylistItem(
            source = Source.VK,
            id = nativeId,
            title = raw.text("title").ifEmpty { appText(R.string.msg_playlist) },
            subtitle = subtitle,
            trackCount = raw.optInt("count", 0),
            coverUrl = cover
        )
    }

    private fun mapRawAlbum(raw: JSONObject): AlbumItem? {
        val ownerId = raw.text("owner_id")
        val albumId = raw.text("id")
        if (ownerId.isEmpty() || albumId.isEmpty()) return null
        val accessKey = raw.text("access_key")
        val nativeId = "${ownerId}_${albumId}_${accessKey}"
        val artists = raw.optJSONArray("main_artists").orEmpty().objects().map { it.text("name") }.filter { it.isNotEmpty() }
            .ifEmpty { listOf(raw.text("artist")).filter { it.isNotEmpty() } }
        val year = raw.optInt("year", 0).takeIf { it > 0 }
        val cover = extractVkThumb(raw.opt("photo")) ?: extractVkThumb(raw.opt("thumb"))
        return AlbumItem(
            source = Source.VK,
            id = nativeId,
            title = raw.text("title").ifEmpty { appText(R.string.msg_album) },
            artist = artists.joinToString(", "),
            year = year,
            coverUrl = cover
        )
    }

    private fun mapRawArtist(raw: JSONObject): ArtistItem? {
        val id = raw.text("id").ifEmpty { raw.text("domain") }
        val name = raw.text("name")
        if (id.isEmpty() || name.isEmpty()) return null
        val cover = extractVkThumb(raw.opt("photo"))
        return ArtistItem(
            source = Source.VK,
            id = id,
            name = name,
            coverUrl = cover
        )
    }

    private fun extractWaveMixId(response: JSONObject?): String? {
        val mixes = response?.optJSONArray("audio_stream_mixes")?.objects().orEmpty()
        if (mixes.isEmpty()) return null
        val preferred = mixes.firstOrNull { mix ->
            val common = mix.optJSONObject("titles")?.text("common_state").orEmpty()
            common.contains("волна", ignoreCase = true) ||
                common.contains("wave", ignoreCase = true) ||
                common.contains("микс", ignoreCase = true) ||
                common.contains("mix", ignoreCase = true)
        } ?: mixes.first()
        return preferred.text("id").ifEmpty { null }
    }

    private fun playlistDedupeKey(nativeId: String): String {
        val parts = nativeId.split('_')
        return if (parts.size >= 2) "${parts[0]}_${parts[1]}" else nativeId
    }
}

/** VK thumbnails arrive as a sized object (`photo_600`..`photo_68`), an array of them, or a plain URL. */
internal fun extractVkThumb(raw: Any?): String? = when (raw) {
    is String -> raw.takeIf { it.startsWith("https://") }
    is JSONArray -> {
        var found: String? = null
        // For artist photos, the last element is usually highest resolution; for playlist thumbs, any valid tile works.
        for (i in raw.length() - 1 downTo 0) {
            val candidate = extractVkThumb(raw.opt(i))
            if (candidate != null) {
                found = candidate
                break
            }
        }
        found
    }
    is JSONObject -> {
        listOf("photo_600", "photo_300", "photo_270", "photo_135", "photo_68", "url", "src")
            .firstNotNullOfOrNull { key -> raw.text(key).takeIf { it.startsWith("https://") } }
    }
    else -> null
}

/** Parse both modern VK `audio.add` object (`{ items: [{ new_owner_id, new_audio_id }] }`) and legacy scalar id. */
internal fun parseVkAddResult(response: Any?, accountId: String?): String? = when (response) {
    is JSONObject -> {
        val first = response.optJSONArray("items")?.optJSONObject(0)
        val newOwner = first?.text("new_owner_id")?.ifEmpty { null } ?: accountId
        val newAudio = first?.text("new_audio_id")?.ifEmpty { null }
        if (!newOwner.isNullOrEmpty() && !newAudio.isNullOrEmpty()) "${newOwner}_${newAudio}" else null
    }
    is Number -> {
        val audioId = response.toLong()
        if (audioId > 0L && !accountId.isNullOrEmpty()) "${accountId}_${audioId}" else null
    }
    is String -> {
        val clean = response.trim()
        if (VK_AUDIO_ID.matches(clean) && !accountId.isNullOrEmpty()) "${accountId}_${clean}" else null
    }
    else -> null
}


internal fun vkDeleteConfirmed(value: Any?): Boolean = value == true || value?.toString() == "1"

private fun boundedVkCache(): MutableMap<String, String> =
    Collections.synchronizedMap(object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 16000
    })
