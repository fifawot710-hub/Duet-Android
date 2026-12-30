package app.duet.mobile.playback

import app.duet.mobile.appText
import app.duet.mobile.R

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.localId
import app.duet.mobile.queue.vkId

internal const val HISTORY_MIN_LISTEN_MS = 30_000L
internal const val HISTORY_MAX_STEP_MS = 10_000L

/**
 * Pure threshold rule for counting a playback session as a real play:
 * at least 30 seconds of actual playback, OR at least half of a short track (5..60 s).
 */
internal fun qualifiesForHistory(listenedMs: Long, durationMs: Long): Boolean {
    if (listenedMs >= HISTORY_MIN_LISTEN_MS) return true
    if (durationMs in 5_000L..60_000L && listenedMs >= durationMs / 2L) return true
    return false
}

internal data class TrackedPlayback(
    val mediaKey: String,
    val service: Source,
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val coverUrl: String?,
    val origin: String,
    val rescuedFrom: Source? = null
)

/**
 * Service-side local listening journal tracker.
 * Accumulates only real playing intervals (capped per tick so sleep/stalls never inflate listen time)
 * and emits a single [PlayHistoryRow] once per track play when flushed after meeting the threshold.
 */
internal class HistoryTracker(
    private val isEnabled: () -> Boolean,
    private val onCommit: (PlayHistoryRow) -> Unit,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallNowMs: () -> Long = System::currentTimeMillis,
    private val onProgress: (id: Long, listenedMs: Long) -> Unit = { _, _ -> }
) {
    private var current: TrackedPlayback? = null
    private var playing = false
    private var lastTickMs: Long? = null
    private var listenedMs = 0L
    private var committedMs = 0L
    private var playId = 0L

    fun onTrackChanged(next: TrackedPlayback?) {
        if (current != null && next != null && current?.mediaKey == next.mediaKey) {
            // Update enriched metadata (e.g. duration or rescue status) without restarting listen timer.
            current = next
            return
        }
        flushCurrent()
        current = next
        listenedMs = 0L
        committedMs = 0L
        lastTickMs = if (playing && next != null) clockMs() else null
    }

    fun onPlayingChanged(isPlaying: Boolean) {
        if (playing == isPlaying) return
        accumulateStep()
        playing = isPlaying
        if (playing) {
            lastTickMs = if (current != null) clockMs() else null
        } else {
            lastTickMs = null
            // Commit once the user pauses after listening past the threshold, so kill/reboot can't lose it.
            commitIfQualified()
        }
    }

    fun onHeartbeat() {
        if (!playing || current == null) return
        accumulateStep()
    }

    fun onTrackRestarted() {
        flushCurrent()
        listenedMs = 0L
        committedMs = 0L
        lastTickMs = if (playing && current != null) clockMs() else null
    }

    fun flushCurrent() {
        accumulateStep()
        commitIfQualified()
        lastTickMs = if (playing && current != null) clockMs() else null
    }

    private fun accumulateStep() {
        val prev = lastTickMs ?: return
        val now = clockMs()
        val delta = (now - prev).coerceIn(0L, HISTORY_MAX_STEP_MS)
        if (isEnabled()) listenedMs += delta
        lastTickMs = now
    }

    private fun commitIfQualified() {
        val item = current ?: return
        if (!isEnabled() || listenedMs <= committedMs) return
        if (committedMs > 0) {
            committedMs = listenedMs
            onProgress(playId, listenedMs)
            return
        }
        if (!qualifiesForHistory(listenedMs, item.durationMs)) return
        // Negative IDs do not collide with Room's existing autoincrement sequence.
        playId = java.util.UUID.randomUUID().mostSignificantBits or Long.MIN_VALUE
        committedMs = listenedMs
        onCommit(
            PlayHistoryRow(
                id = playId,
                mediaKey = item.mediaKey,
                service = item.service.name,
                trackId = item.trackId,
                title = item.title,
                artist = item.artist,
                durationMs = item.durationMs.coerceAtLeast(0L),
                listenedMs = listenedMs,
                coverUrl = item.coverUrl,
                playedAtMs = wallNowMs(),
                origin = if (item.rescuedFrom != null) "RESCUED" else item.origin,
                rescuedFrom = item.rescuedFrom?.name
            )
        )
    }

    companion object {
        fun fromMedia(
            mediaId: String?,
            title: String,
            artist: String,
            durationMs: Long,
            coverUrl: String?,
            origin: String,
            rescuedFrom: Source?
        ): TrackedPlayback? {
            if (mediaId.isNullOrBlank()) return null
            val (service, nativeId) = fullId(mediaId)?.let { Source.YANDEX to it }
                ?: vkId(mediaId)?.let { Source.VK to it }
                ?: localId(mediaId)?.let { Source.LOCAL to it }
                ?: return null
            return TrackedPlayback(
                mediaKey = mediaId,
                service = service,
                trackId = nativeId,
                title = title.ifBlank { appText(R.string.msg_untitled) },
                artist = artist,
                durationMs = durationMs.coerceAtLeast(0L),
                coverUrl = coverUrl,
                origin = origin,
                rescuedFrom = rescuedFrom
            )
        }
    }
}

internal enum class HistoryPeriod(val calendarDays: Long?) {
    WEEK(7), MONTH(30), ALL(null)
}

internal data class TopTrackStat(
    val track: Track,
    val plays: Int,
    val minutes: Int
)

internal data class TopArtistStat(
    val name: String,
    val plays: Int,
    val minutes: Int
)

internal data class HistoryStats(
    val totalPlays: Int = 0,
    val totalMinutes: Int = 0,
    val totalMs: Long = 0,
    val distinctTracks: Int = 0,
    val distinctArtists: Int = 0,
    val activeDays: Int = 0,
    val bestDate: LocalDate? = null,
    val bestDayMs: Long = 0,
    val wavePlays: Int = 0,
    val sourceMs: Map<String, Long> = emptyMap(),
    val yandexPlays: Int = 0,
    val vkPlays: Int = 0,
    val localPlays: Int = 0,
    val rescuedCount: Int = 0,
    val topTracks: List<TopTrackStat> = emptyList(),
    val topArtists: List<TopArtistStat> = emptyList()
)

internal fun PlayHistoryRow.toTrackOrNull(): Track? {
    val src = runCatching { Source.valueOf(service) }.getOrNull() ?: return null
    return runCatching {
        Track(
            source = src,
            id = trackId,
            title = title,
            artist = artist,
            duration = durationMs,
            coverUrl = coverUrl
        )
    }.getOrNull()
}

internal fun computeHistoryStats(
    rows: List<PlayHistoryRow>,
    period: HistoryPeriod,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault()
): HistoryStats {
    // Include today and the previous N-1 dates, not N*24 hours spanning N+1 dates.
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val cutoff = period.calendarDays?.let {
        today.minusDays(it - 1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    val filtered = if (cutoff != null) rows.filter { it.playedAtMs in cutoff..nowMs } else rows
    if (filtered.isEmpty()) return HistoryStats()

    var totalMs = 0L
    var yaPlays = 0
    var vkPlays = 0
    var localPlays = 0
    var rescued = 0
    var wavePlays = 0
    val byDay = mutableMapOf<LocalDate, Long>()
    val byService = mutableMapOf<String, Long>()

    class TrackAcc(var latest: PlayHistoryRow, var plays: Int = 0, var ms: Long = 0L)
    class ArtistAcc(var displayName: String, var plays: Int = 0, var ms: Long = 0L)

    val byTrack = LinkedHashMap<String, TrackAcc>()
    val byArtist = LinkedHashMap<String, ArtistAcc>()

    for (row in filtered) {
        val ms = row.listenedMs.coerceAtLeast(0L)
        totalMs += ms
        val day = Instant.ofEpochMilli(row.playedAtMs).atZone(zone).toLocalDate()
        byDay[day] = (byDay[day] ?: 0L) + ms
        byService[row.service] = (byService[row.service] ?: 0L) + ms
        if (row.origin == "WAVE" || row.origin == "TRACK_WAVE") wavePlays++
        when (row.service) {
            Source.YANDEX.name -> yaPlays++
            Source.VK.name -> vkPlays++
            Source.LOCAL.name -> localPlays++
        }
        if (!row.rescuedFrom.isNullOrBlank()) rescued++

        val tKey = trackMatchKey(row.artist, row.title).ifEmpty { row.mediaKey }
        val tAcc = byTrack.getOrPut(tKey) { TrackAcc(row) }
        tAcc.plays++
        tAcc.ms += ms
        if (row.playedAtMs >= tAcc.latest.playedAtMs) tAcc.latest = row

        val primaryArtist = row.artist.split(',', ';').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (primaryArtist.isNotEmpty()) {
            val aKey = primaryArtist.lowercase().replace('ё', 'е')
            val aAcc = byArtist.getOrPut(aKey) { ArtistAcc(primaryArtist) }
            aAcc.plays++
            aAcc.ms += ms
        }
    }

    val topTracks = byTrack.values
        .sortedWith(compareByDescending<TrackAcc> { it.plays }.thenByDescending { it.ms })
        .asSequence()
        .mapNotNull { acc ->
            val track = acc.latest.toTrackOrNull() ?: return@mapNotNull null
            TopTrackStat(track = track, plays = acc.plays, minutes = (acc.ms / 60_000L).toInt())
        }
        .take(5).toList()

    val topArtists = byArtist.values
        .sortedWith(compareByDescending<ArtistAcc> { it.plays }.thenByDescending { it.ms })
        .take(5)
        .map { TopArtistStat(name = it.displayName, plays = it.plays, minutes = (it.ms / 60_000L).toInt()) }

    val best = byDay.entries.maxWithOrNull(compareBy({ it.value }, { it.key }))
    return HistoryStats(
        totalMs = totalMs,
        distinctTracks = byTrack.size,
        distinctArtists = byArtist.size,
        activeDays = byDay.size,
        bestDate = best?.key,
        bestDayMs = best?.value ?: 0L,
        wavePlays = wavePlays,
        sourceMs = byService,
        totalPlays = filtered.size,
        totalMinutes = (totalMs / 60_000L).toInt(),
        yandexPlays = yaPlays,
        vkPlays = vkPlays,
        localPlays = localPlays,
        rescuedCount = rescued,
        topTracks = topTracks,
        topArtists = topArtists
    )
}
