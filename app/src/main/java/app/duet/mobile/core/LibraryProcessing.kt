package app.duet.mobile.core

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.playback.trackMatchKey
import kotlin.math.abs

internal enum class LibrarySort(private val labelId: Int, private val shortLabelId: Int) {
    ADDED_DESC(R.string.msg_newest_first, R.string.msg_newest),
    ADDED_ASC(R.string.msg_oldest_first, R.string.msg_oldest),
    TITLE_ASC(R.string.msg_title_a_z, R.string.msg_title),
    ARTIST_ASC(R.string.msg_artist_a_z, R.string.msg_artist),
    DOWNLOADED_FIRST(R.string.msg_downloaded_first, R.string.msg_downloaded_656);

    val label: String get() = appText(labelId)
    val shortLabel: String get() = appText(shortLabelId)

    companion object {
        fun fromName(raw: String?): LibrarySort =
            entries.firstOrNull { it.name == raw } ?: ADDED_DESC
    }
}

internal enum class DuplicatePriority(private val labelId: Int) {
    YANDEX_FIRST(R.string.msg_prefer_yandex),
    VK_FIRST(R.string.msg_prefer_vk);

    val label: String get() = appText(labelId)

    companion object {
        fun fromName(raw: String?): DuplicatePriority =
            entries.firstOrNull { it.name == raw } ?: YANDEX_FIRST
    }
}

internal data class DeduplicatedResult(
    val tracks: List<Track>,
    val hiddenCount: Int
)

private const val DEDUP_DURATION_TOLERANCE_MS = 5_000L

/**
 * Hides cross-service / local duplicate recordings in the unified "Все" library view.
 * Two tracks are treated as duplicates when their normalized `trackMatchKey` matches and
 * their durations are within ±5 s (or either has unknown duration 0).
 * Keeps the highest-priority playable copy in place: available > downloaded > preferred service.
 */
internal fun deduplicateTracks(
    tracks: List<Track>,
    downloadedKeys: Set<String>,
    priority: DuplicatePriority
): DeduplicatedResult {
    if (tracks.size <= 1) return DeduplicatedResult(tracks, 0)

    fun score(track: Track): Int {
        var s = 0
        if (track.available) s += 100
        if (track.source == Source.LOCAL || track.key in downloadedKeys) s += 20
        s += when (priority) {
            DuplicatePriority.YANDEX_FIRST -> when (track.source) {
                Source.YANDEX -> 10
                Source.VK -> 6
                Source.LOCAL -> 3
            }
            DuplicatePriority.VK_FIRST -> when (track.source) {
                Source.VK -> 10
                Source.YANDEX -> 6
                Source.LOCAL -> 3
            }
        }
        return s
    }

    fun durationsMatch(a: Long, b: Long): Boolean {
        if (a <= 0L || b <= 0L) return true
        return abs(a - b) <= DEDUP_DURATION_TOLERANCE_MS
    }

    val result = ArrayList<Track>(tracks.size)
    // Map normalized matchKey -> list of indices inside `result`
    val buckets = HashMap<String, MutableList<Int>>(tracks.size)
    var hidden = 0

    for (track in tracks) {
        val mKey = trackMatchKey(track.artist, track.title)
        if (mKey.isEmpty()) {
            result.add(track)
            continue
        }
        val bucket = buckets[mKey]
        val dupIdx = bucket?.firstOrNull { idx ->
            val existing = result[idx]
            // Never collapse two different IDs from the same source unless identical key
            (existing.source != track.source || existing.key == track.key) &&
                durationsMatch(existing.duration, track.duration)
        }
        if (dupIdx == null) {
            val newIdx = result.size
            result.add(track)
            buckets.getOrPut(mKey) { ArrayList(2) }.add(newIdx)
        } else {
            hidden++
            if (score(track) > score(result[dupIdx])) {
                result[dupIdx] = track
            }
        }
    }

    return DeduplicatedResult(result, hidden)
}

internal fun sortLibraryTracks(
    tracks: List<Track>,
    sort: LibrarySort,
    downloadedKeys: Set<String>
): List<Track> {
    if (tracks.size <= 1) return tracks
    return when (sort) {
        LibrarySort.ADDED_DESC -> tracks
        LibrarySort.ADDED_ASC -> tracks.asReversed()
        LibrarySort.TITLE_ASC -> tracks.sortedWith(
            compareBy<Track> { normalize(it.title) }.thenBy { normalize(it.artist) }
        )
        LibrarySort.ARTIST_ASC -> tracks.sortedWith(
            compareBy<Track> { normalize(it.artist).ifEmpty { "\uFFFF" } }.thenBy { normalize(it.title) }
        )
        LibrarySort.DOWNLOADED_FIRST -> tracks.sortedByDescending {
            it.source == Source.LOCAL || it.key in downloadedKeys
        }
    }
}

internal fun primaryArtistName(artist: String): String =
    artist.split(',', ';', '&')
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        .orEmpty()

/** The text field narrows the screen, not the snapshot sent to the player. */
internal fun favoriteOrder(
    tracks: List<Track>, source: Source?, sort: LibrarySort, downloaded: Set<String>,
    hideDuplicates: Boolean, priority: DuplicatePriority
): DeduplicatedResult {
    val filtered = tracks.matching(source, "")
    val result = if (hideDuplicates && source == null) deduplicateTracks(filtered, downloaded, priority)
        else DeduplicatedResult(filtered, 0)
    return result.copy(tracks = sortLibraryTracks(result.tracks, sort, downloaded))
}
