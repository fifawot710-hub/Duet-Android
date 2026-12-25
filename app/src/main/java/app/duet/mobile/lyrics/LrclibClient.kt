package app.duet.mobile.lyrics

import app.duet.mobile.BuildConfig
import app.duet.mobile.core.http
import java.net.URLEncoder
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Open, key-free synced lyrics lookup via LRCLIB (https://lrclib.net).
 * Sends only artist name, track title and optional duration — never account data or tokens.
 */
internal object LrclibClient {
    private const val BASE = "https://lrclib.net/api/get"
    private val USER_AGENT = "DuetAndroid/${BuildConfig.VERSION_NAME} (https://github.com/fifawot710-hub/Duet-Android)"

    fun fetch(artist: String, title: String, durationMs: Long): TrackLyrics? {
        val primaryArtist = extractPrimaryArtist(artist)
        val cleanTitle = title.trim()
        if (primaryArtist.isEmpty() || cleanTitle.isEmpty()) return null

        val seconds = if (durationMs > 0L) (durationMs / 1000.0).roundToInt() else 0
        val exact = if (seconds > 0) query(primaryArtist, cleanTitle, seconds) else null
        val payload = exact ?: query(primaryArtist, cleanTitle, null) ?: return null
        return parseLrclibPayload(payload)
    }

    internal fun extractPrimaryArtist(artist: String): String =
        artist.split(',', ';', '&')
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()

    internal fun parseLrclibPayload(rawJson: String): TrackLyrics? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        return buildLrclibLyrics(
            instrumental = obj.optBoolean("instrumental", false),
            syncedLyrics = obj.optString("syncedLyrics", ""),
            plainLyrics = obj.optString("plainLyrics", "")
        )
    }

    internal fun buildLrclibLyrics(
        instrumental: Boolean,
        syncedLyrics: String?,
        plainLyrics: String?
    ): TrackLyrics? {
        if (instrumental) return null

        val synced = syncedLyrics?.trim().orEmpty()
        if (synced.isNotEmpty() && synced != "null") {
            val lines = parseLrc(synced)
            if (lines.isNotEmpty()) {
                return TrackLyrics(
                    text = lines.joinToString("\n") { it.text },
                    lines = lines,
                    source = LyricsSource.LRCLIB
                )
            }
        }

        val plain = plainLyrics?.trim().orEmpty()
        return if (plain.isNotEmpty() && plain != "null") {
            TrackLyrics(text = plain, lines = emptyList(), source = LyricsSource.LRCLIB)
        } else null
    }

    private fun query(artist: String, title: String, seconds: Int?): String? {
        val params = buildString {
            append("artist_name=").append(URLEncoder.encode(artist, "UTF-8"))
            append("&track_name=").append(URLEncoder.encode(title, "UTF-8"))
            if (seconds != null && seconds > 0) append("&duration=").append(seconds)
        }
        return runCatching {
            val (status, body) = http(
                url = "$BASE?$params",
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Accept" to "application/json"
                )
            )
            if (status == 200) body else null
        }.getOrNull()
    }
}
