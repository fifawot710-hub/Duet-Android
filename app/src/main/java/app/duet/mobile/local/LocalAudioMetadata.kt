package app.duet.mobile.local

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.LocalFolderRow
import app.duet.mobile.database.LocalTrackRow
import java.net.URLDecoder
import java.nio.charset.Charset
import java.security.MessageDigest

internal enum class LocalFolderMode(
    private val labelId: Int,
    private val shortLabelId: Int,
    private val hintId: Int
) {
    ALWAYS_IN_LIBRARY(
        labelId = R.string.msg_always_in_library,
        shortLabelId = R.string.msg_always,
        hintId = R.string.msg_show_alongside_vk_and_yandex_and
    ),
    OFFLINE_ONLY(
        labelId = R.string.msg_only_when_offline,
        shortLabelId = R.string.msg_offline_only,
        hintId = R.string.msg_show_only_in_offline_mode_to
    );

    val label: String get() = appText(labelId)
    val shortLabel: String get() = appText(shortLabelId)
    val hint: String get() = appText(hintId)

    companion object {
        fun fromName(raw: String?): LocalFolderMode =
            entries.firstOrNull { it.name == raw } ?: ALWAYS_IN_LIBRARY
    }
}

internal const val LOCAL_ART_PREFIX = "localart:"

private val SUPPORTED_AUDIO_EXTS = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma")
private val LEADING_TRACK_NO = Regex("""^\s*\d{1,3}\s*[.\-_)]\s*""")
private val DASH_SPLIT = Regex("""\s+[-—–]\s+""")
private val WIN1251: Charset = runCatching { Charset.forName("windows-1251") }.getOrDefault(Charsets.UTF_8)

internal fun isAudioFileName(fileName: String): Boolean {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext in SUPPORTED_AUDIO_EXTS
}

/**
 * Prevents Duet's own `Music/Duet` downloads folder from being scanned twice as raw local files
 * when the user adds their whole `Music` folder.
 */
internal fun isDuetDownloadsPath(pathOrDocumentId: String): Boolean {
    val decoded = runCatching { URLDecoder.decode(pathOrDocumentId, "UTF-8") }.getOrDefault(pathOrDocumentId)
    val normalized = decoded.replace('\\', '/').lowercase()
    return normalized.endsWith("/music/duet") ||
        normalized.contains("/music/duet/") ||
        normalized.endsWith(":music/duet") ||
        normalized.contains(":music/duet/")
}

internal fun localTrackIdForUri(fileUri: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(fileUri.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

/**
 * Fixes classic Russian MP3 ID3v1/v2 mojibake where Windows-1251 bytes were decoded as ISO-8859-1
 * (e.g. "Åãîð Ëåòîâ" -> "Егор Летов"). Never touches valid UTF-8 Russian or normal Latin strings.
 */
internal fun repairCyrillicMojibake(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty()) return ""
    var hasCyrillic = false
    var highLatinCount = 0
    var nonSpaceCount = 0
    for (ch in text) {
        if (ch in '\u0400'..'\u04FF') hasCyrillic = true
        if (!ch.isWhitespace()) {
            nonSpaceCount++
            val code = ch.code
            if (code in 0xC0..0xFF || code == 0xA8 || code == 0xB8) {
                highLatinCount++
            }
        }
    }
    if (hasCyrillic || nonSpaceCount == 0) return text
    if (highLatinCount * 10 < nonSpaceCount * 4) return text
    if (text.any { it.code > 0xFF }) return text

    val bytes = ByteArray(text.length) { idx -> text[idx].code.toByte() }
    val decoded = String(bytes, WIN1251).trim()
    val decodedCyrillic = decoded.count { it in '\u0410'..'\u044F' || it == 'Ё' || it == 'ё' }
    return if (decodedCyrillic >= highLatinCount / 2 && decodedCyrillic > 0) decoded else text
}

/**
 * Fallback parser when an audio file has missing/empty ID3 tags: strips extension and leading
 * track number (`01. Artist - Title.mp3` -> `"Artist" to "Title"`).
 */
internal fun parseFilenameMetadata(fileName: String): Pair<String, String> {
    val withoutExt = fileName.substringBeforeLast('.').trim()
    if (withoutExt.isEmpty()) return "" to appText(R.string.msg_untitled)
    val stripped = LEADING_TRACK_NO.replaceFirst(withoutExt, "").trim().ifEmpty { withoutExt }
    val cleaned = if (' ' !in stripped && '_' in stripped) stripped.replace('_', ' ') else stripped
    val parts = DASH_SPLIT.split(cleaned, limit = 2)
    return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
        parts[0].trim() to parts[1].trim()
    } else {
        "" to cleaned
    }
}

internal fun extractDisplayFolderName(treeUri: String): String {
    val decoded = runCatching { URLDecoder.decode(treeUri, "UTF-8") }.getOrDefault(treeUri)
    val afterColon = decoded.substringAfterLast(':', decoded)
    val lastSeg = afterColon.trimEnd('/').substringAfterLast('/')
    return lastSeg.ifBlank { appText(R.string.msg_device_folder) }
}

internal fun filterLocalTracksForMode(
    tracks: List<LocalTrackRow>,
    folders: List<LocalFolderRow>,
    offlineActive: Boolean
): List<LocalTrackRow> {
    if (tracks.isEmpty() || folders.isEmpty()) return emptyList()
    val allowedFolders = folders.mapNotNullTo(HashSet()) { folder ->
        val mode = LocalFolderMode.fromName(folder.mode)
        if (offlineActive || mode == LocalFolderMode.ALWAYS_IN_LIBRARY) folder.treeUri else null
    }
    if (allowedFolders.isEmpty()) return emptyList()
    return tracks.filter { it.folderUri in allowedFolders }
}

internal fun LocalTrackRow.toTrack(): Track = Track(
    source = Source.LOCAL,
    id = id,
    title = title.ifBlank { fileName.substringBeforeLast('.') },
    artist = artist,
    duration = durationMs.coerceAtLeast(0L),
    albumId = null,
    available = true,
    coverUrl = if (hasEmbeddedArt) "$LOCAL_ART_PREFIX$fileUri" else null,
    localUri = fileUri
)
