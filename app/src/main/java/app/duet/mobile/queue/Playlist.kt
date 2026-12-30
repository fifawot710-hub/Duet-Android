package app.duet.mobile.queue

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track

enum class AudioFormat { MP3, HLS, AUTO }

data class QueueSource(
    val key: String, val title: String, val artist: String, val format: AudioFormat,
    val durationMs: Long = 0L, val coverUrl: String? = null,
    val occurrence: Long? = null
) {
    init { require(KEY.matches(key)) }
    val address: String get() = "duet://$key"
    private companion object { val KEY = Regex("[a-z0-9_-]+/[a-zA-Z0-9_-]+") }
}

internal fun Track.previewSource(): QueueSource {
    require(source == Source.YANDEX)
    return QueueSource("preview/$id",title,appText(R.string.msg_yandex_preview, artist),AudioFormat.MP3,duration.coerceAtLeast(0L),coverUrl)
}

internal fun Track.fullSource(): QueueSource {
    require(source == Source.YANDEX)
    return QueueSource("yandex/$id",title,artist,AudioFormat.MP3,duration.coerceAtLeast(0L),coverUrl)
}

/** A track of a connected service or local device file; the address is resolved when opened. */
internal fun Track.streamSource(): QueueSource = when (source) {
    Source.YANDEX -> fullSource()
    Source.VK -> QueueSource("vk/$id", title, artist, AudioFormat.AUTO, duration.coerceAtLeast(0L), coverUrl)
    Source.LOCAL -> QueueSource("local/$id", title, artist, AudioFormat.AUTO, duration.coerceAtLeast(0L), coverUrl)
}

internal data class PlaybackPlan(val items: List<QueueSource>, val start: Int)

internal fun Track.isDirectlyPlayable(connected: Set<Source>, offlineReadyKeys: Set<String> = emptySet()): Boolean =
    available && (source == Source.LOCAL || source in connected || key in offlineReadyKeys)

/** Global search can select a recording outside favorites. Never substitute by title. */
internal fun favoritePlayback(
    order: List<Track>, selected: Track, connected: Set<Source>, offlineReadyKeys: Set<String>,
    offline: Boolean, allowOutside: Boolean = false
): PlaybackPlan? {
    if (offline && !selected.isDirectlyPlayable(emptySet(), offlineReadyKeys)) return null
    val inOrder = order.indexOfFirst { it.key == selected.key }
    val tracks = when {
        inOrder < 0 && !allowOutside -> return null
        inOrder < 0 -> listOf(selected) + order
        allowOutside && !order[inOrder].available -> order.toMutableList().apply { set(inOrder, selected) }
        else -> order
    }
    return playlist(tracks, selected, if (offline) emptySet() else connected, offlineReadyKeys)
}

/** Snapshot only the playable tracks. A preview is never part of a full queue. */
internal fun playlist(
    visible: List<Track>,
    selected: Track,
    connected: Set<Source>,
    offlineReadyKeys: Set<String> = emptySet()
): PlaybackPlan? {
    if (!selected.available) return null
    if (!selected.isDirectlyPlayable(connected, offlineReadyKeys)) {
        return if (selected.source == Source.YANDEX && visible.any { it.key == selected.key })
            PlaybackPlan(listOf(selected.previewSource()), 0) else null
    }
    var start = -1
    val items = buildList {
        for (track in visible) {
            if (!track.isDirectlyPlayable(connected, offlineReadyKeys)) continue
            if (track.key == selected.key) start = size
            add(track.streamSource())
        }
    }
    return if (start >= 0) PlaybackPlan(items, start) else null
}

internal fun itemService(key: String) = when {
    fullId(key) != null -> Source.YANDEX
    vkId(key) != null -> Source.VK
    localId(key) != null -> Source.LOCAL
    else -> null
}

private val previewKey = Regex("preview/([0-9]{1,18})")
private val fullKey = Regex("yandex/([0-9]{1,18})")
private val vkKey = Regex("vk/(-?[0-9]{1,18}_[0-9]{1,18})")
private val localKey = Regex("local/([a-zA-Z0-9_-]{1,64})")
internal fun previewId(key: String) = previewKey.matchEntire(key)?.groupValues?.get(1)
internal fun fullId(key: String) = fullKey.matchEntire(key)?.groupValues?.get(1)
internal fun vkId(key: String) = vkKey.matchEntire(key)?.groupValues?.get(1)
internal fun localId(key: String) = localKey.matchEntire(key)?.groupValues?.get(1)
