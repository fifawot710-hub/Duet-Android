package app.duet.mobile.lyrics

import app.duet.mobile.appText
import app.duet.mobile.R

internal enum class LyricsSource(private val labelId: Int) {
    YANDEX(R.string.msg_yandex_music),
    VK(R.string.msg_vk_music),
    LRCLIB(R.string.msg_lrclib),
    LOCAL(R.string.msg_local_lrc_file);

    val label: String get() = appText(labelId)
}

internal data class LyricLine(
    val atMs: Long,
    val text: String
)

internal data class TrackLyrics(
    val text: String,
    val lines: List<LyricLine>,
    val source: LyricsSource
) {
    val synced: Boolean get() = lines.isNotEmpty()
}

private val LRC_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

/**
 * Parse standard LRC lyrics (including lines with multiple timestamp tags such as
 * `[00:12.34][01:05.00]Chorus`). Empty lines and metadata tags like `[ar:...]` are skipped.
 */
internal fun parseLrc(raw: String): List<LyricLine> {
    if (raw.isBlank()) return emptyList()
    val out = ArrayList<LyricLine>()
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        val matches = LRC_TAG_REGEX.findAll(trimmed).toList()
        if (matches.isEmpty()) continue
        val textStart = matches.last().range.last + 1
        val text = if (textStart <= trimmed.length) trimmed.substring(textStart).trim() else ""
        if (text.isEmpty()) continue
        for (m in matches) {
            val min = m.groupValues[1].toLongOrNull() ?: continue
            val sec = m.groupValues[2].toLongOrNull() ?: continue
            val fracRaw = m.groupValues[3]
            val millis = when (fracRaw.length) {
                0 -> 0L
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                else -> fracRaw.take(3).toLongOrNull() ?: 0L
            }
            val atMs = (min * 60L + sec) * 1000L + millis
            out.add(LyricLine(atMs = atMs, text = text))
        }
    }
    out.sortBy { it.atMs }
    return out
}

/**
 * Find the currently highlighted synced lyric line index for a given playback position.
 * Uses a small 150ms look-ahead so line transitions feel crisp in rhythm with vocals.
 * Returns -1 before the first line begins.
 */
internal fun activeLyricIndex(lines: List<LyricLine>, positionMs: Long, leadMs: Long = 150L): Int {
    if (lines.isEmpty()) return -1
    val target = positionMs.coerceAtLeast(0L) + leadMs
    var lo = 0
    var hi = lines.lastIndex
    var best = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].atMs <= target) {
            best = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return best
}
