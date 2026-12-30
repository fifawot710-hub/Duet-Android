package app.duet.mobile.playback

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track

/** Preference for explicit "radio from track" only, not autoplay or the main station. */
internal enum class TrackWaveSource {
    SAME, YANDEX, VK, ASK;

    fun targets(original: Source): List<Source> = when (this) {
        SAME -> if (original == Source.LOCAL) listOf(Source.YANDEX, Source.VK) else listOf(original)
        YANDEX -> listOf(Source.YANDEX)
        VK -> listOf(Source.VK)
        ASK -> emptyList() // Resolved in the UI before sending a command.
    }

    suspend fun resolve(seed: Track, lookup: suspend (Track, Source) -> Track?): Track? {
        for (target in targets(seed.source)) {
            if (seed.source == target) return seed
            lookup(seed, target)?.takeIf { it.source == target && it.available }?.let { return it }
        }
        return null
    }

    companion object {
        fun read(name: String?) = entries.firstOrNull { it.name == name } ?: SAME
    }
}
