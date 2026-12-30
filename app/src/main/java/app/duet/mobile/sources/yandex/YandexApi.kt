package app.duet.mobile.sources.yandex

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.AlbumItem
import app.duet.mobile.core.ArtistItem
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.WaveChoiceOption
import app.duet.mobile.core.WaveTuning
import app.duet.mobile.core.WaveTuningGroup
import app.duet.mobile.core.asArray
import app.duet.mobile.core.asObject
import app.duet.mobile.core.encodeForm
import app.duet.mobile.core.http
import app.duet.mobile.core.StreamFailure
import app.duet.mobile.core.StreamReason
import app.duet.mobile.core.StreamStage
import app.duet.mobile.core.streamStep
import app.duet.mobile.core.objects
import app.duet.mobile.core.orEmpty
import app.duet.mobile.core.text
import app.duet.mobile.lyrics.LyricsSource
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.lyrics.parseLrc
import app.duet.mobile.playback.TrackLoudness
import app.duet.mobile.sources.SessionExpiredError
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

/**
 * Client for the endpoints the Яндекс.Музыка apps use. The API is not
 * documented publicly; shapes here are defensive — every field is read through
 * a guard so a server-side change degrades one row instead of throwing.
 */

private const val BASE = "https://api.music.yandex.net"

/** Sent by the official mobile client; some endpoints 400 without it. */
private const val CLIENT_HEADER = "YandexMusicAndroid/24023621"

/** Long-standing signing salt for Yandex Music download links. */
private const val SIGN_SALT = "XGRlBW9FXlekgbPrRHuSiA"

/** Signing key for Yandex Music lyrics endpoint. */
private const val LYRICS_SALT = "p93jhgh689SBReK6ghtw62"

private val NUMERIC_ID = Regex("[0-9]+")

/** A track as the API describes it, reduced to what the catalogue shows. */
internal class YandexTrack(
    val id: String,
    val title: String,
    val artists: List<String>,
    val albumId: String?,
    val durationMs: Long,
    val available: Boolean = true,
    val coverUrl: String? = null,
    val r128: TrackLoudness? = null
)

internal class YandexSearchRaw(
    val tracks: List<YandexTrack>,
    val playlists: List<PlaylistItem>,
    val albums: List<AlbumItem>,
    val artists: List<ArtistItem>
)

internal class YandexWaveBatch(
    val tracks: List<YandexTrack>,
    val batchId: String?
)

internal class YandexStationRaw(
    val values: Map<String, String>,
    val allowed: Map<String, List<String>>
)

internal class YandexApi(@Volatile private var token: String) {
    fun setToken(token: String) {
        this.token = token
    }

    class Status(
        val uid: String,
        val displayName: String,
        val avatarUrl: String?,
        val hasPlus: Boolean? = null
    )

    fun accountStatus(): Status {
        val root = get("/account/status").asObject()
        val account = root.optJSONObject("account").asObject()
        val uid = account.text("uid")
        if (uid.isEmpty()) throw SessionExpiredError(Source.YANDEX)
        val plus = root.optJSONObject("plus")
        val hasPlus = if (plus != null && plus.has("hasPlus")) plus.optBoolean("hasPlus", false) else null
        return Status(
            uid = uid,
            displayName = account.text("displayName").ifEmpty { account.text("login") }.ifEmpty { appText(R.string.msg_yandex) },
            avatarUrl = account.text("avatarUrl").ifEmpty { null }?.let { "https://avatars.yandex.net/get-yapic/$it/islands-200" },
            hasPlus = hasPlus
        )
    }

    /** Liked track ids + revision, newest first — lightweight check before hydrating metadata. */
    fun likedTrackRefs(uid: String): YandexLikedRefs {
        val library = get("/users/$uid/likes/tracks").asObject().optJSONObject("library").asObject()
        val revision = library.optLong("revision", -1L).takeIf { it >= 0L }
        // A missing list is not proof that the user removed every favourite.
        val items = library.getJSONArray("tracks")
        val refs = List(items.length()) { index ->
            val item = items.getJSONObject(index)
            val trackId = item.text("id").also { require(it.isNotBlank()) }
            val album = item.text("albumId")
            if (album.isNotEmpty()) "$trackId:$album" else trackId
        }
        return YandexLikedRefs(revision, refs)
    }

    /** Liked track ids, newest first — the ids alone, as the API returns them. */
    fun likedTrackIds(uid: String): List<String> = likedTrackRefs(uid).refs

    /**
     * Hydrate ids into full tracks. The endpoint takes a POST form, not a query,
     * and rejects very long id lists — отсюда страницы. Страницы уходят
     * одновременно, а не одна за другой: тысяча лайков — это четыре запроса, и
     * выстраивать их в очередь означало складывать четыре задержки сети подряд.
     */
    suspend fun tracks(ids: List<String>): List<YandexTrack> {
        if (ids.isEmpty()) return emptyList()

        val pages = ids.chunked(250)
        val hydrated = coroutineScope {
            pages.map { page ->
                async(Dispatchers.IO) {
                    post("/tracks", encodeForm("trackIds" to page.joinToString(","), "withPositions" to "false")).asArray()
                }
            }.awaitAll()
        }

        val out = mutableListOf<YandexTrack>()
        // Порядок страниц сохраняется, поэтому список остаётся тем же, что и был.
        for (data in hydrated) for (raw in data.objects()) toTrack(raw)?.let(out::add)
        return out
    }

    fun playlists(uid: String): List<PlaylistItem> {
        val list = get("/users/$uid/playlists/list").asArray().objects()
        return list.mapNotNull { raw ->
            val kind = raw.text("kind")
            if (kind.isEmpty()) return@mapNotNull null
            val ownerUid = raw.optJSONObject("owner")?.text("uid")?.ifEmpty { null } ?: uid
            PlaylistItem(
                source = Source.YANDEX,
                id = "$ownerUid:$kind",
                title = raw.text("title").ifEmpty { appText(R.string.msg_playlist) },
                subtitle = raw.text("description").ifEmpty { null },
                trackCount = raw.optInt("trackCount", 0),
                coverUrl = yandexCoverFrom(raw.opt("cover")) ?: yandexCoverUrl(raw.text("ogImage"))
            )
        }
    }

    fun playlistTracks(ownerUid: String, kind: String): List<YandexTrack> {
        val data = get("/users/$ownerUid/playlists/$kind").asObject()
        return data.optJSONArray("tracks").orEmpty().objects()
            .mapNotNull { entry -> toTrack(entry.optJSONObject("track") ?: entry) }
    }

    fun albumTracks(albumId: String): List<YandexTrack> {
        val data = get("/albums/$albumId/with-tracks").asObject()
        val volumes = data.optJSONArray("volumes") ?: return emptyList()
        val out = mutableListOf<YandexTrack>()
        for (i in 0 until volumes.length()) {
            val disc = volumes.optJSONArray(i) ?: continue
            for (raw in disc.objects()) toTrack(raw)?.let(out::add)
        }
        return out
    }

    fun artistTracks(artistId: String): List<YandexTrack> {
        val data = get("/artists/$artistId/tracks?page=0&page-size=100").asObject()
        return data.optJSONArray("tracks").orEmpty().objects().mapNotNull(::toTrack)
    }

    fun search(query: String): YandexSearchRaw {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val data = get("/search?text=$encoded&type=all&page=0&nocorrect=false").asObject()

        val tracks = data.optJSONObject("tracks")?.optJSONArray("results").orEmpty().objects()
            .mapNotNull(::toTrack)

        val playlists = data.optJSONObject("playlists")?.optJSONArray("results").orEmpty().objects()
            .mapNotNull { raw ->
                val ownerUid = raw.optJSONObject("owner")?.text("uid").orEmpty()
                val kind = raw.text("kind")
                if (ownerUid.isEmpty() || kind.isEmpty()) return@mapNotNull null
                val ownerName = raw.optJSONObject("owner")?.text("name")?.ifEmpty { null }
                PlaylistItem(
                    source = Source.YANDEX,
                    id = "$ownerUid:$kind",
                    title = raw.text("title").ifEmpty { appText(R.string.msg_playlist) },
                    subtitle = ownerName,
                    trackCount = raw.optInt("trackCount", 0),
                    coverUrl = yandexCoverFrom(raw.opt("cover")) ?: yandexCoverUrl(raw.text("ogImage"))
                )
            }

        val albums = data.optJSONObject("albums")?.optJSONArray("results").orEmpty().objects()
            .mapNotNull { raw ->
                val id = raw.text("id")
                if (id.isEmpty()) return@mapNotNull null
                val artists = raw.optJSONArray("artists").orEmpty().objects()
                    .map { it.text("name") }.filter { it.isNotEmpty() }.joinToString(", ")
                val year = raw.optInt("year", 0).takeIf { it > 0 }
                AlbumItem(
                    source = Source.YANDEX,
                    id = id,
                    title = raw.text("title").ifEmpty { appText(R.string.msg_album) },
                    artist = artists,
                    year = year,
                    coverUrl = yandexCoverUrl(raw.text("coverUri")) ?: yandexCoverUrl(raw.text("ogImage"))
                )
            }

        val artists = data.optJSONObject("artists")?.optJSONArray("results").orEmpty().objects()
            .mapNotNull { raw ->
                val id = raw.text("id")
                val name = raw.text("name")
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                ArtistItem(
                    source = Source.YANDEX,
                    id = id,
                    name = name,
                    coverUrl = yandexCoverFrom(raw.opt("cover")) ?: yandexCoverUrl(raw.text("ogImage"))
                )
            }

        return YandexSearchRaw(tracks, playlists, albums, artists)
    }

    fun setLiked(uid: String, trackId: String, liked: Boolean) {
        val action = if (liked) "add-multiple" else "remove"
        confirmReaction(post("/users/$uid/likes/tracks/$action", encodeForm("track-ids" to trackId)))
    }

    fun dislike(uid: String, trackId: String) {
        confirmReaction(post("/users/$uid/dislikes/tracks/add-multiple", encodeForm("track-ids" to trackId)))
    }

    private fun confirmReaction(result: Any?) {
        if (result == null || result === JSONObject.NULL || result == false || result == 0 ||
            result is JSONObject && (result.has("error") || result.opt("success") == false)) {
            throw IOException(appText(R.string.msg_yandex_didn_t_confirm_the_change))
        }
    }

    /** Personal "Моя волна" station batch. */
    fun wave(afterId: String? = null): YandexWaveBatch = stationWave("user:onyourwave", afterId)

    /** Infinite radio station seeded from a single track (`track:<id>`). */
    fun trackWave(seedTrackId: String, afterId: String? = null): YandexWaveBatch =
        stationWave("track:${URLEncoder.encode(seedTrackId, "UTF-8")}", afterId)

    private fun stationWave(stationId: String, afterId: String?): YandexWaveBatch {
        val suffix = if (afterId.isNullOrBlank()) "" else "&queue=${URLEncoder.encode(afterId, "UTF-8")}"
        val data = get("/rotor/station/$stationId/tracks?settings2=true$suffix").asObject()
        val tracks = data.optJSONArray("sequence").orEmpty().objects()
            .mapNotNull { item -> item.optJSONObject("track")?.let(::toTrack) }
        val batchId = data.text("batchId").ifEmpty { null }
        return YandexWaveBatch(tracks, batchId)
    }

    /** Live station settings and allowed choices reported by Yandex rotor. */
    fun stationSettings(): YandexStationRaw? {
        val info = get("/rotor/station/user:onyourwave/info").asArray()
        val first = info.optJSONObject(0) ?: return null
        val settingsObj = first.optJSONObject("settings2") ?: JSONObject()
        val values = linkedMapOf<String, String>()
        val keys = settingsObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = settingsObj.text(k)
            if (v.isNotEmpty()) values[k] = v
        }
        val restrictions = first.optJSONObject("station")?.optJSONObject("restrictions2") ?: JSONObject()
        val allowed = linkedMapOf<String, List<String>>()
        val rKeys = restrictions.keys()
        while (rKeys.hasNext()) {
            val k = rKeys.next()
            val arr = restrictions.optJSONObject(k)?.optJSONArray("possibleValues") ?: continue
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val v = when (item) {
                    is JSONObject -> item.text("value").ifEmpty { item.text("name") }
                    null, JSONObject.NULL -> ""
                    else -> item.toString()
                }
                if (v.isNotEmpty()) list.add(v)
            }
            if (list.isNotEmpty()) allowed[k] = list
        }
        return YandexStationRaw(values, allowed)
    }

    /** Persist complete station settings JSON (Yandex rejects partial objects and form encoding). */
    fun setStationSettings(values: Map<String, String>): Boolean {
        val payload = JSONObject()
        for ((k, v) in values) payload.put(k, v)
        val (status, _) = http(
            url = "$BASE/rotor/station/user:onyourwave/settings3",
            method = "POST",
            headers = headers() + ("Content-Type" to "application/json"),
            body = payload.toString()
        )
        if (status == 401 || status == 403) throw SessionExpiredError(Source.YANDEX)
        return status in 200..299
    }

    /** Rotor feedback advances the station so it stops repeating the opening batch. */
    fun rotorFeedback(
        batchId: String?,
        type: String,
        trackId: String? = null,
        playedSeconds: Int? = null,
        stationId: String = "user:onyourwave"
    ) {
        val payload = JSONObject().apply {
            put("type", type)
            put("timestamp", Instant.now().toString())
            put("from", "android-duet")
            if (!trackId.isNullOrBlank()) put("trackId", trackId)
            if (playedSeconds != null) put("totalPlayedSeconds", playedSeconds.coerceAtLeast(0))
        }
        val query = if (!batchId.isNullOrBlank()) "?batch-id=${URLEncoder.encode(batchId, "UTF-8")}" else ""
        runCatching {
            postJson("/rotor/station/$stationId/feedback$query", payload.toString())
        }
    }

    /** Fetch synced (LRC) or plain lyrics for a track using Yandex HMAC-SHA256 signature. */
    fun lyrics(trackId: String): TrackLyrics? {
        if (!NUMERIC_ID.matches(trackId)) return null
        val lrcRaw = fetchLyricsFormat(trackId, "LRC")
        if (!lrcRaw.isNullOrBlank()) {
            val lines = parseLrc(lrcRaw)
            if (lines.isNotEmpty()) {
                return TrackLyrics(
                    text = lines.joinToString("\n") { it.text },
                    lines = lines,
                    source = LyricsSource.YANDEX
                )
            }
        }
        val plain = fetchLyricsFormat(trackId, "TEXT")?.trim()
        return if (!plain.isNullOrEmpty()) {
            TrackLyrics(text = plain, lines = emptyList(), source = LyricsSource.YANDEX)
        } else null
    }

    private fun fetchLyricsFormat(trackId: String, format: String): String? {
        val stamp = System.currentTimeMillis() / 1000L
        val sign = signYandexLyrics(trackId, stamp)
        val encodedSign = URLEncoder.encode(sign, "UTF-8")
        return runCatching {
            val data = get("/tracks/$trackId/lyrics?format=$format&timeStamp=$stamp&sign=$encodedSign").asObject()
            val downloadUrl = data.text("downloadUrl")
            val uri = runCatching { URI(downloadUrl) }.getOrNull() ?: return null
            if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
            // Never attach OAuth headers to external lyrics CDN download URLs.
            val (status, body) = http(downloadUrl, headers = mapOf("Accept" to "text/plain; charset=utf-8"))
            if (status in 200..299) body.trim().takeIf { it.isNotEmpty() } else null
        }.getOrElse {
            if (it is SessionExpiredError || it is java.util.concurrent.CancellationException) throw it
            null
        }
    }

    /**
     * Resolve a playable url. Two hops: ask for the available downloads, then
     * fetch the chosen one's descriptor and sign it. Links expire within minutes,
     * so this runs at play time.
     */
    fun streamUrl(trackId: String, preferredBitrateKbps: Int = 192): String {
        val list = streamStep(StreamStage.INFO) {
            get("/tracks/$trackId/download-info").asArray().objects()
        }
            .filter { it.text("downloadInfoUrl").isNotEmpty() }
        if (list.isEmpty()) throw StreamFailure(StreamStage.INFO, appText(R.string.msg_yandex_returned_no_track_url), StreamReason.EMPTY)

        val candidates = list.map { obj ->
            YandexDownloadCandidate(
                url = obj.text("downloadInfoUrl"),
                codec = obj.text("codec").lowercase(),
                bitrateKbps = obj.optInt("bitrateInKbps", 0)
            )
        }
        val chosen = pickYandexDownloadCandidate(candidates, preferredBitrateKbps)
            ?: throw StreamFailure(StreamStage.INFO, appText(R.string.msg_no_suitable_yandex_stream), StreamReason.NO_FORMAT)

        val descriptor = streamStep(StreamStage.DESCRIPTOR) {
            val (status, body) = http(jsonDescriptorUrl(chosen.url), headers = headers())
            if (status !in 200..299) throw StreamFailure(StreamStage.DESCRIPTOR,
                appText(R.string.msg_yandex_error_fetching_track_url, status), StreamReason.HTTP, status)
            JSONObject(body)
        }
        val host = descriptor.text("host")
        val path = descriptor.text("path")
        val ts = descriptor.text("ts")
        val s = descriptor.text("s")
        val issue = if (descriptor.has("error") && host.isEmpty()) StreamReason.RESPONSE
            else mediaDescriptorIssue(host, path, ts, s)
        if (issue != null) {
            throw StreamFailure(StreamStage.DESCRIPTOR, appText(R.string.msg_couldn_t_verify_yandex_response), issue)
        }

        val sign = MessageDigest.getInstance("MD5")
            .digest((SIGN_SALT + path.substring(1) + s).toByteArray()).toHexString()
        return "https://$host/get-mp3/$sign/$ts$path"
    }

    // ---- transport ----

    private fun headers(): Map<String, String> = mapOf(
        "Authorization" to "OAuth $token",
        "X-Yandex-Music-Client" to CLIENT_HEADER,
        "Accept" to "application/json"
    )

    private fun get(path: String): Any? = request(path)

    private fun post(path: String, body: String): Any? =
        request(path, "POST", mapOf("Content-Type" to "application/x-www-form-urlencoded"), body)

    private fun postJson(path: String, jsonBody: String): Any? =
        request(path, "POST", mapOf("Content-Type" to "application/json"), jsonBody)

    /** The `result` of an answer; 401 and 403 mean the session is gone. */
    private fun request(
        path: String, method: String = "GET", extra: Map<String, String> = emptyMap(), body: String? = null
    ): Any? {
        val (status, text) = http("$BASE$path", method, headers() + extra, body)
        if (status == 401 || status == 403) throw SessionExpiredError(Source.YANDEX, status)
        if (status !in 200..299) {
            if (path.endsWith("/download-info")) throw StreamFailure(StreamStage.INFO,
                appText(R.string.msg_yandex_music_error, status), StreamReason.HTTP, status)
            throw IOException(appText(R.string.msg_yandex_music_error, status))
        }

        val payload = JSONObject(text)
        if (payload.has("error")) {
            val error = payload.optJSONObject("error")?.text("message")?.ifEmpty { null }
            if (path.endsWith("/download-info")) throw StreamFailure(StreamStage.INFO,
                appText(R.string.msg_yandex_music_returned_an_error), StreamReason.RESPONSE)
            throw IOException(error ?: appText(R.string.msg_yandex_music_returned_an_error))
        }
        return payload.opt("result")
    }
}

internal data class YandexDownloadCandidate(
    val url: String,
    val codec: String,
    val bitrateKbps: Int
)

/**
 * Select the closest MP3 stream matching [preferredBitrateKbps]:
 * - >= 320: highest available MP3 bitrate
 * - <= 192: highest MP3 bitrate that does not exceed target (or lowest available if all exceed it)
 */
internal fun pickYandexDownloadCandidate(
    candidates: List<YandexDownloadCandidate>,
    preferredBitrateKbps: Int
): YandexDownloadCandidate? {
    if (candidates.isEmpty()) return null
    val pool = candidates.filter { it.codec.isEmpty() || it.codec == "mp3" }.ifEmpty { candidates }
    if (preferredBitrateKbps >= 320) {
        return pool.maxByOrNull { it.bitrateKbps }
    }
    return pool.filter { it.bitrateKbps in 1..preferredBitrateKbps }.maxByOrNull { it.bitrateKbps }
        ?: pool.minByOrNull { if (it.bitrateKbps > 0) it.bitrateKbps else Int.MAX_VALUE }
}

/** A track row; null when the service listed one without a valid numeric id. */
private fun toTrack(raw: JSONObject): YandexTrack? {
    val rawId = raw.text("id").ifEmpty { raw.text("trackId") }.substringBefore(':')
    if (!NUMERIC_ID.matches(rawId)) return null
    val album = raw.optJSONArray("albums").orEmpty().optJSONObject(0)
    val coverUri = raw.text("coverUri").ifEmpty { album?.text("coverUri").orEmpty() }
    val r128Obj = raw.optJSONObject("r128")
    val r128 = if (r128Obj != null && r128Obj.has("i") && r128Obj.has("tp")) {
        val i = r128Obj.optDouble("i", Double.NaN)
        val tp = r128Obj.optDouble("tp", Double.NaN)
        if (i.isFinite() && tp.isFinite() && i in -60.0..0.0 && tp in -60.0..6.0) {
            TrackLoudness(i.toFloat(), tp.toFloat())
        } else null
    } else null
    return YandexTrack(
        id = rawId,
        title = raw.text("title").ifEmpty { appText(R.string.msg_untitled) },
        artists = raw.optJSONArray("artists").orEmpty().objects().map { it.text("name") }.filter { it.isNotEmpty() },
        albumId = album?.text("id")?.ifEmpty { null },
        durationMs = raw.optLong("durationMs"),
        // Missing `available` means available; only explicit false marks a track unavailable.
        available = raw.opt("available") != false,
        coverUrl = yandexCoverUrl(coverUri),
        r128 = r128
    )
}

internal fun yandexCoverFrom(raw: Any?): String? = when (raw) {
    is String -> yandexCoverUrl(raw)
    is JSONObject -> {
        val direct = raw.text("uri")
        if (direct.isNotEmpty()) yandexCoverUrl(direct)
        else {
            val items = raw.optJSONArray("itemsUri")
            val first = if (items != null && items.length() > 0) items.optString(0) else null
            yandexCoverUrl(first)
        }
    }
    is JSONArray -> if (raw.length() > 0) yandexCoverFrom(raw.opt(0)) else null
    else -> null
}

internal fun yandexCoverUrl(rawUri: String?): String? {
    val clean = rawUri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val sized = if (clean.contains("%%")) clean.replace("%%", "400x400") else "$clean/400x400"
    val full = when {
        sized.startsWith("https://") -> sized
        sized.startsWith("http://") -> "https://" + sized.removePrefix("http://")
        sized.startsWith("//") -> "https:$sized"
        else -> "https://$sized"
    }
    return full.takeIf { it.startsWith("https://") && !it.contains(' ') }
}

private val YANDEX_TUNING_ORDER = listOf("moodEnergy", "language", "diversity")

private val YANDEX_TUNING_LABELS: Map<String, Pair<Int, Map<String, Int>>> = mapOf(
    "moodEnergy" to (R.string.msg_mood to mapOf(
        "all" to R.string.msg_any,
        "active" to R.string.msg_energetic,
        "fun" to R.string.msg_happy,
        "calm" to R.string.msg_calm,
        "sad" to R.string.msg_sad
    )),
    "language" to (R.string.msg_language to mapOf(
        "any" to R.string.msg_any_795,
        "russian" to R.string.msg_russian,
        "not-russian" to R.string.msg_other_languages,
        "without-words" to R.string.msg_instrumental
    )),
    "diversity" to (R.string.msg_selection to mapOf(
        "default" to R.string.msg_as_usual,
        "favorite" to R.string.msg_favorites_801,
        "discover" to R.string.msg_discoveries,
        "popular" to R.string.msg_popular
    ))
)

internal fun signYandexLyrics(trackId: String, timestampSec: Long): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(LYRICS_SALT.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    val digest = mac.doFinal("$trackId$timestampSec".toByteArray(Charsets.UTF_8))
    return Base64.getEncoder().encodeToString(digest)
}

internal fun buildYandexWaveTuning(
    values: Map<String, String>,
    allowed: Map<String, List<String>>
): WaveTuning {
    val groups = mutableListOf<WaveTuningGroup>()
    for ((key, options) in allowed) {
        val known = YANDEX_TUNING_LABELS[key] ?: continue
        if (options.isEmpty()) continue
        groups.add(
            WaveTuningGroup(
                key = key,
                labelId = known.first,
                choices = options.map { id -> WaveChoiceOption(id, known.second[id]) }
            )
        )
    }
    groups.sortBy { YANDEX_TUNING_ORDER.indexOf(it.key).let { idx -> if (idx < 0) 99 else idx } }
    return WaveTuning(values = values, groups = groups)
}

// The same field occurs in both full and preview responses. Preserve leading zeros and case.
internal fun validMediaTimestamp(value: String): Boolean =
    value.length in 1..32 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

internal fun validMediaDescriptor(host: String, path: String, timestamp: String): Boolean =
    addressIssue(host, path, timestamp) == null

internal fun mediaDescriptorIssue(host: String, path: String, timestamp: String, s: String): StreamReason? =
    addressIssue(host, path, timestamp) ?: if (s.isEmpty()) StreamReason.S_MISSING else null

/** Untrusted descriptor fields must not change the HTTPS authority or escape the path. */
private fun addressIssue(host: String, path: String, timestamp: String): StreamReason? {
    if (host.isEmpty()) return StreamReason.HOST_MISSING
    if (host.length > 253) return StreamReason.HOST_INVALID
    val normalized = host.lowercase()
    if (listOf(".yandex.net", ".yandex.ru", ".yandex.com").none { normalized.endsWith(it) }) {
        return StreamReason.HOST_DOMAIN
    }
    val origin = runCatching { URI("https://$host") }.getOrNull()
    if (origin == null || !origin.host.equals(host, ignoreCase = true)) return StreamReason.HOST_INVALID
    if (path.isEmpty()) return StreamReason.PATH_MISSING
    if (path.length !in 2..8192 || !path.startsWith('/') || path.startsWith("//")) return StreamReason.PATH_INVALID
    val uri = runCatching { URI("https://$host$path") }.getOrNull() ?: return StreamReason.PATH_INVALID
    if (!uri.host.equals(host, ignoreCase = true) || uri.rawUserInfo != null || uri.port != -1 ||
        uri.rawFragment != null || uri.rawQuery != null || uri.path.split('/').any { it == ".." || it == "." }) {
        return StreamReason.PATH_INVALID
    }
    if (timestamp.isEmpty()) return StreamReason.TS_MISSING
    if (!validMediaTimestamp(timestamp)) return StreamReason.TS_FORMAT
    return null
}

// Keep the original escaped query bytes and never append parameters after a fragment.
internal fun jsonDescriptorUrl(address: String): String {
    val base = address.substringBefore('#')
    val prefix = base.substringBefore('?')
    val query = base.substringAfter('?', "")
    val fields = query.split('&').filterNot { it.substringBefore('=') == "format" || it.isEmpty() }
    return prefix + "?" + (fields + "format=json").joinToString("&")
}
