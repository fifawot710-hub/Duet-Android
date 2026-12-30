package app.duet.mobile.downloads

import app.duet.mobile.appText
import app.duet.mobile.R

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.Source
import app.duet.mobile.lyrics.LyricLine
import app.duet.mobile.lyrics.LyricsSource
import app.duet.mobile.lyrics.TrackLyrics
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class PublishedAudioFile(
    val fileUri: String,
    val relativePath: String,
    val sizeBytes: Long
)

/**
 * Handles saving downloaded tracks into the public `Music/Duet` folder (via MediaStore on
 * Android 10–16 without extra storage permissions, and public Music/Duet on Android 8–9),
 * plus dedicated offline cover/lyrics storage inside app files so offline tracks stay complete.
 */
internal object DuetStorage {
    private const val MIN_FREE_SPACE_BYTES = 150L * 1024L * 1024L
    private val INVALID_FS_CHARS = Regex("""[<>:"/\\|?*\u0000-\u001F]""")
    private val MULTI_SPACES = Regex("""\s+""")

    fun sanitizeFileSegment(raw: String, fallback: String, maxLen: Int = 72): String {
        val cleaned = raw
            .replace("..", " ")
            .replace(INVALID_FS_CHARS, " ")
            .replace(MULTI_SPACES, " ")
            .trim(' ', '.', '-')
            .take(maxLen)
            .dropLastWhile { it.isHighSurrogate() }
            .trim(' ', '.', '-')
        return cleaned.ifEmpty { fallback }
    }

    fun buildDownloadFileName(artist: String, title: String, trackId: String, extension: String): String {
        val safeArtist = sanitizeFileSegment(artist, "Unknown", maxLen = 60)
        val safeTitle = sanitizeFileSegment(title, "Track", maxLen = 64)
        val safeId = trackId.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
            .take(32)
            .ifEmpty { "id" }
        val safeExt = extension.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "mp3" }
        // Leave space for a collision suffix on older devices. File systems limit bytes, not chars.
        val suffix = " [$safeId].$safeExt"
        val label = "$safeArtist - $safeTitle"
        var end = label.length
        while (end > 0 && label.substring(0, end).toByteArray().size + suffix.length > 224) {
            end = label.offsetByCodePoints(end, -1)
        }
        return label.substring(0, end).trimEnd() + suffix
    }

    fun serviceSubfolder(service: Source): String = when (service) {
        Source.YANDEX -> "Yandex"
        Source.VK -> "VK"
        Source.LOCAL -> "Local"
    }

    fun mimeForExtension(extension: String): String = when (extension.lowercase()) {
        "aac", "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/mpeg"
    }

    fun hasEnoughStorage(context: Context, minFreeBytes: Long = MIN_FREE_SPACE_BYTES): Boolean = runCatching {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        val stat = StatFs(baseDir.absolutePath)
        stat.availableBytes >= minFreeBytes
    }.getOrDefault(true)

    fun publishToMusicDuet(
        context: Context,
        service: Source,
        fileName: String,
        extension: String,
        title: String,
        artist: String,
        durationMs: Long,
        tempFile: File
    ): PublishedAudioFile {
        val size = tempFile.length()
        if (size <= 0L) throw IOException(appText(R.string.msg_downloaded_file_is_empty))
        val sub = serviceSubfolder(service)
        val relDir = "${Environment.DIRECTORY_MUSIC}/Duet/$sub"
        val relPath = "$relDir/$fileName"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeForExtension(extension))
                put(MediaStore.Audio.Media.RELATIVE_PATH, relDir)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
                if (title.isNotBlank()) put(MediaStore.Audio.Media.TITLE, title)
                if (artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, artist)
                if (durationMs > 0L) put(MediaStore.Audio.Media.DURATION, durationMs)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException(appText(R.string.msg_couldn_t_create_a_file_in))
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(tempFile).use { input ->
                        input.copyTo(out, bufferSize = 32_768)
                    }
                } ?: throw IOException(appText(R.string.msg_couldn_t_write_to_music_duet))
                val publish = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                check(resolver.update(uri, publish, null, null) == 1) { appText(R.string.msg_couldn_t_publish_file) }
                return PublishedAudioFile(uri.toString(), relPath, size)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }

        // Android 8–9: write directly to public Music/Duet if permitted, else app's external Music/Duet.
        val hasWritePerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        @Suppress("DEPRECATION")
        val rootDir = if (hasWritePerm) {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Duet/$sub")
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "Duet/$sub")
        }
        rootDir.mkdirs()
        // Never overwrite a pre-existing user file on Android 8/9.
        var target = File(rootDir, fileName)
        if (!target.createNewFile()) {
            target = File(rootDir, "${fileName.substringBeforeLast('.')} - ${System.nanoTime()}.$extension")
            check(target.createNewFile()) { appText(R.string.msg_file_name_already_in_use) }
        }
        try {
            FileInputStream(tempFile).use { input ->
                FileOutputStream(target).use { out ->
                    input.copyTo(out, bufferSize = 32_768)
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf(mimeForExtension(extension)),
                null
            )
        }
        return PublishedAudioFile(
            fileUri = Uri.fromFile(target).toString(),
            relativePath = "$relDir/${target.name}",
            sizeBytes = target.length()
        )
    }

    /**
     * Converts Java's legacy single-slash `file:/path` URI (produced by `File.toURI()`)
     * into canonical Android `file:///path` so Media3, BitmapLoader, and CoverCache accept it uniformly.
     */
    fun normalizeFileUri(uriOrPath: String?): String? {
        val raw = uriOrPath?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            raw.startsWith("file:///") -> raw
            raw.startsWith("file:/") -> "file://" + raw.removePrefix("file:")
            raw.startsWith("/") -> "file://$raw"
            else -> raw
        }
    }

    fun filePathFromFileUri(uriOrPath: String?): String? {
        val normalized = normalizeFileUri(uriOrPath) ?: return null
        if (!normalized.startsWith("file://")) return null
        return runCatching { URI(normalized).path }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { normalized.toUri().path }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    // A provider error is not proof of deletion. Never discard the index on an I/O failure.
    fun audioExists(context: Context, fileUri: String): Boolean? {
        if (fileUri.isBlank()) return false
        return try {
            val uri = fileUri.toUri()
            when (uri.scheme) {
                "content" -> context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length != 0L }
                "file" -> uri.path?.let { File(it).let { f -> f.isFile && f.length() > 0L } }
                else -> null
            }
        } catch (_: java.io.FileNotFoundException) {
            false
        } catch (_: Exception) {
            null
        }
    }

    fun deleteAudioFile(context: Context, fileUri: String): Boolean {
        if (fileUri.isBlank()) return true
        return runCatching {
            val uri = fileUri.toUri()
            when (uri.scheme) {
                "content" -> context.contentResolver.delete(uri, null, null) > 0 ||
                    context.contentResolver.query(uri, arrayOf("_id"), null, null, null)?.use { it.count == 0 } == true
                "file" -> deleteLocalAuxFile(fileUri)
                else -> false
            }
        }.getOrDefault(false)
    }

    fun offlineCoversDir(context: Context): File = File(context.applicationContext.filesDir, "offline_covers")
    fun offlineLyricsDir(context: Context): File = File(context.applicationContext.filesDir, "offline_lyrics")

    fun saveOfflineCover(context: Context, trackKey: String, httpsUrl: String?): String? {
        val clean = httpsUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (clean.startsWith("file:")) {
            val existingPath = filePathFromFileUri(clean) ?: return null
            val existingFile = File(existingPath)
            if (existingFile.isFile && existingFile.length() > 0L) {
                return Uri.fromFile(existingFile).toString()
            }
            return null
        }
        if (!clean.startsWith("https://")) return null
        return runCatching {
            val bytes = CoverCache.readDiskRawBytes(context, clean)
                ?: downloadHttpsSmall(clean, maxBytes = 2 * 1024 * 1024)
                ?: return null
            val dir = offlineCoversDir(context)
            dir.mkdirs()
            val file = File(dir, sha256Short(trackKey) + ".img")
            val tmp = File(dir, file.name + ".tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(file)) {
                tmp.delete()
                return null
            }
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    fun deleteLocalAuxFile(uriOrPath: String?): Boolean {
        if (uriOrPath.isNullOrBlank()) return true
        return runCatching {
            val path = if (uriOrPath.startsWith("file:")) uriOrPath.toUri().path else uriOrPath
            val file = File(requireNotNull(path))
            file.delete() || java.nio.file.Files.notExists(file.toPath())
        }.getOrDefault(false)
    }

    fun saveOfflineLyrics(context: Context, trackKey: String, lyrics: TrackLyrics): String? = runCatching {
        val dir = offlineLyricsDir(context)
        dir.mkdirs()
        val file = File(dir, sha256Short(trackKey) + ".json")
        val root = JSONObject().apply {
            put("synced", lyrics.synced)
            put("source", lyrics.source.name)
            put("text", lyrics.text)
            val arr = JSONArray()
            for (line in lyrics.lines) {
                arr.put(JSONObject().put("ms", line.atMs).put("t", line.text))
            }
            put("lines", arr)
        }
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            return null
        }
        file.absolutePath
    }.getOrNull()

    fun readOfflineLyrics(path: String?): TrackLyrics? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val file = File(path)
            if (!file.isFile) return null
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val sourceName = root.optString("source", LyricsSource.LRCLIB.name)
            val source = runCatching { LyricsSource.valueOf(sourceName) }.getOrDefault(LyricsSource.LRCLIB)
            val text = root.optString("text", "")
            val arr = root.optJSONArray("lines")
            val lines = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(LyricLine(o.optLong("ms", 0L), o.optString("t", "")))
                    }
                }
            }
            TrackLyrics(text = text, lines = lines, source = source)
        }.getOrNull()
    }

    private fun downloadHttpsSmall(url: String, maxBytes: Int): ByteArray? {
        var current = url
        for (hop in 0..3) {
            val conn = runCatching { URL(current).openConnection() as HttpURLConnection }.getOrNull() ?: return null
            var next: String? = null
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8_000
                conn.readTimeout = 12_000
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")?.trim() ?: return null
                    val resolved = URI(current).resolve(loc)
                    if (!resolved.scheme.equals("https", ignoreCase = true)) return null
                    next = resolved.toASCIIString()
                } else if (code in 200..299) {
                    return conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) return null
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                } else {
                    return null
                }
            } catch (_: Exception) {
                return null
            } finally {
                conn.disconnect()
            }
            current = next ?: return null
        }
        return null
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
