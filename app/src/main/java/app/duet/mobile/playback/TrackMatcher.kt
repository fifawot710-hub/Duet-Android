package app.duet.mobile.playback

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

private val BRACKETS_REGEX = Regex("\\(.*?\\)|\\[.*?]")
private val FEAT_REGEX = Regex("\\b(?:feat\\.?|ft\\.?|prod\\.?)\\b", RegexOption.IGNORE_CASE)
private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}]+")

/** Max duration difference (5 s) between two services' masters for the same track. */
internal const val TWIN_DURATION_TOLERANCE_MS = 5_000L

/**
 * Coarse normalized key for identifying the same song across Yandex and VK,
 * ignoring "(remastered)", "[live]", "feat."/"ft." and punctuation differences.
 */
private fun matchPart(value: String): String =
    java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC)
        .lowercase()
        .replace('ё', 'е')
        .replace(BRACKETS_REGEX, " ")
        .replace(FEAT_REGEX, " ")
        .replace(NON_ALNUM_REGEX, "")

internal fun trackMatchKey(artist: String, title: String): String {
    val name = matchPart(title)
    val performer = matchPart(artist)
    if (name.isEmpty() || performer.isEmpty()) return ""
    return "$performer:$name"
}

/**
 * Pick the exact twin of a track among search candidates from the other service.
 * Requires matching normalized artist+title key, availability, and (when duration is known)
 * duration within ±5 seconds so remixes, covers and live versions are rejected.
 */
internal fun pickTwinTrack(
    originalTitle: String,
    originalArtist: String,
    originalDurationMs: Long,
    candidates: List<Track>,
    toleranceMs: Long = TWIN_DURATION_TOLERANCE_MS
): Track? {
    val targetKey = trackMatchKey(originalArtist, originalTitle)
    if (targetKey.isEmpty()) return null
    val matched = candidates.filter { candidate ->
        candidate.available && trackMatchKey(candidate.artist, candidate.title) == targetKey
    }
    if (matched.isEmpty()) return null
    if (originalDurationMs <= 0L) return matched.first()

    val withDuration = matched.filter { it.duration > 0L }
    if (withDuration.isEmpty()) return matched.first()
    val best = withDuration.minByOrNull { abs(it.duration - originalDurationMs) } ?: return null
    return best.takeIf { abs(it.duration - originalDurationMs) <= toleranceMs }
}

/**
 * In-memory registry of tracks rescued from the other service during playback
 * (maps queue mediaId -> service that actually supplied the audio stream)
 * plus a short negative cache so failed lookups don't spam search endpoints.
 */
internal object TrackRescueRegistry {
    private const val MISS_TTL_MS = 15 * 60 * 1000L
    private const val MAX_ENTRIES = 128

    private val rescuedMap = ConcurrentHashMap<String, Source>()
    private val twinMap = ConcurrentHashMap<String, Track>()
    private val misses = ConcurrentHashMap<String, Long>()

    private val _rescued = MutableStateFlow<Map<String, Source>>(emptyMap())
    val rescued: StateFlow<Map<String, Source>> = _rescued.asStateFlow()

    fun recordRescued(mediaKey: String, twin: Track) {
        if (rescuedMap.size >= MAX_ENTRIES) {
            rescuedMap.keys.firstOrNull()?.let {
                rescuedMap.remove(it)
                twinMap.remove(it)
            }
        }
        rescuedMap[mediaKey] = twin.source
        twinMap[mediaKey] = twin
        misses.remove(mediaKey)
        _rescued.value = HashMap(rescuedMap)
    }

    fun twinFor(mediaKey: String): Track? = twinMap[mediaKey]

    fun rescuedFrom(mediaKey: String): Source? = rescuedMap[mediaKey]

    fun recordMiss(mediaKey: String, nowMs: Long = System.currentTimeMillis()) {
        if (misses.size >= MAX_ENTRIES) misses.clear()
        misses[mediaKey] = nowMs
    }

    fun isRecentMiss(mediaKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val at = misses[mediaKey] ?: return false
        if (nowMs - at > MISS_TTL_MS) {
            misses.remove(mediaKey)
            return false
        }
        return true
    }

    fun clearForService(service: Source) {
        var changed = false
        val iter = rescuedMap.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (e.value == service) {
                iter.remove()
                twinMap.remove(e.key)
                changed = true
            }
        }
        misses.clear()
        if (changed) _rescued.value = HashMap(rescuedMap)
    }

    fun clearAll() {
        rescuedMap.clear()
        twinMap.clear()
        misses.clear()
        _rescued.value = emptyMap()
    }
}
