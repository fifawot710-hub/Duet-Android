package app.duet.mobile.queue

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track

enum class AudioFormat { MP3, HLS, AUTO }

data class QueueSource(
    val key: String, val title: String, val artist: String, val format: AudioFormat,
    val durationMs: Long = 0L, val coverUrl: String? = null
) {
    init { require(KEY.matches(key)) }
    val address: String get() = "duet://$key"
    private companion object { val KEY = Regex("[a-z0-9_-]+/[a-zA-Z0-9_-]+") }
}

internal fun Track.previewSource(): QueueSource {
    require(source == Source.YANDEX)
    return QueueSource("preview/$id",title,"$artist · фрагмент Яндекса",AudioFormat.MP3,duration.coerceAtLeast(0L),coverUrl)
}

internal fun Track.fullSource(): QueueSource {
    require(source == Source.YANDEX)
    return QueueSource("yandex/$id",title,artist,AudioFormat.MP3,duration.coerceAtLeast(0L),coverUrl)
}

/** A track of the service the user has signed in to; the address is asked for when the player opens it. */
internal fun Track.streamSource(): QueueSource = when (source) {
    Source.YANDEX -> fullSource()
    Source.VK -> QueueSource("vk/$id",title,artist,AudioFormat.AUTO,duration.coerceAtLeast(0L),coverUrl)
}

internal data class PlaybackPlan(val items: List<QueueSource>, val start: Int)

/** Snapshot only the displayed, playable tracks. A preview is never part of a full queue. */
internal fun playlist(visible: List<Track>, selected: Track, connected: Set<Source>): PlaybackPlan? {
    if (!selected.available) return null
    if (selected.source !in connected) {
        return if (selected.source == Source.YANDEX && visible.any { it.key == selected.key })
            PlaybackPlan(listOf(selected.previewSource()), 0) else null
    }
    var start = -1
    val items = buildList {
        for (track in visible) {
            if (track.source !in connected || !track.available) continue
            if (track.key == selected.key) start = size
            add(track.streamSource())
        }
    }
    return if (start >= 0) PlaybackPlan(items, start) else null
}

internal fun itemService(key: String) = when {
    fullId(key) != null -> Source.YANDEX
    vkId(key) != null -> Source.VK
    else -> null
}

private val previewKey = Regex("preview/([0-9]{1,18})")
private val fullKey = Regex("yandex/([0-9]{1,18})")
private val vkKey = Regex("vk/(-?[0-9]{1,18}_[0-9]{1,18})")
internal fun previewId(key: String) = previewKey.matchEntire(key)?.groupValues?.get(1)
internal fun fullId(key: String) = fullKey.matchEntire(key)?.groupValues?.get(1)
internal fun vkId(key: String) = vkKey.matchEntire(key)?.groupValues?.get(1)
