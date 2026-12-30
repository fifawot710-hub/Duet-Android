package app.duet.mobile.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.net.toUri
import app.duet.mobile.downloads.DuetStorage
import app.duet.mobile.local.LOCAL_ART_PREFIX
import app.duet.mobile.local.LocalAudioManager
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight cover art cache: in-memory LruCache + 30 MB LRU disk cache in `cacheDir/covers`.
 * Strictly HTTPS, sends zero cookies or auth headers, and never crashes on bad images.
 */
internal object CoverCache {
    private const val DEFAULT_MAX_DISK_BYTES = 30L * 1024L * 1024L
    private const val MAX_SINGLE_BYTES = 2 * 1024 * 1024
    @Volatile private var maxDiskBytes: Long = DEFAULT_MAX_DISK_BYTES
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    private val diskRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val diskChanges: kotlinx.coroutines.flow.StateFlow<Long> = diskRevision
    private val diskLock = Any()

    fun setMaxDiskMb(context: Context, mb: Int) {
        val clamped = mb.coerceIn(10, 200).toLong() * 1024L * 1024L
        val shrunk = clamped < maxDiskBytes
        maxDiskBytes = clamped
        if (shrunk) {
            val dir = File(context.applicationContext.cacheDir, "covers")
            synchronized(diskLock) {
                runCatching { trimDiskLocked(dir) }
            }
        }
    }

    suspend fun diskUsageBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val dir = File(context.applicationContext.cacheDir, "covers")
        synchronized(diskLock) {
            dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".tmp") }
                ?.sumOf { it.length() }
                ?: 0L
        }
    }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        memory.evictAll()
        val dir = File(context.applicationContext.cacheDir, "covers")
        synchronized(diskLock) {
            val cleared = runCatching {
                if (dir.exists()) checkNotNull(dir.listFiles()).forEach {
                    java.nio.file.Files.deleteIfExists(it.toPath())
                }
            }.isSuccess
            diskRevision.value++
            cleared
        }
    }

    fun peek(url: String?): Bitmap? = url?.let { memory.get(it) }

    fun readDiskRawBytes(context: Context, url: String): ByteArray? {
        val dir = File(context.applicationContext.cacheDir, "covers")
        val file = File(dir, hashKey(url))
        synchronized(diskLock) {
            if (!file.isFile || file.length() > MAX_SINGLE_BYTES) return null
            file.setLastModified(System.currentTimeMillis())
            return runCatching { file.inputStream().use { it.readBounded(MAX_SINGLE_BYTES) } }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }

    internal fun isSupportedCoverUri(uri: String?): Boolean {
        val clean = uri?.trim() ?: return false
        return clean.startsWith("https://") ||
            clean.startsWith("file:") ||
            clean.startsWith(LOCAL_ART_PREFIX)
    }

    suspend fun load(context: Context, url: String?): Bitmap? {
        val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        memory.get(clean)?.let { return it }
        return withContext(Dispatchers.IO) {
            memory.get(clean)?.let { return@withContext it }
            when {
                clean.startsWith("file:") -> {
                    val path = DuetStorage.filePathFromFileUri(clean)
                        ?: runCatching { clean.toUri().path }.getOrNull()
                        ?: return@withContext null
                    val bmp = readLocalImage(File(path)) ?: return@withContext null
                    memory.put(clean, bmp)
                    bmp
                }
                clean.startsWith(LOCAL_ART_PREFIX) -> {
                    val dir = File(context.applicationContext.cacheDir, "covers")
                    val file = File(dir, hashKey(clean))
                    readDisk(file)?.let { bmp ->
                        memory.put(clean, bmp)
                        return@withContext bmp
                    }
                    val audioUri = clean.removePrefix(LOCAL_ART_PREFIX)
                    val bytes = LocalAudioManager.readEmbeddedArtBytes(context, audioUri) ?: return@withContext null
                    val bmp = decodeBounded(bytes) ?: return@withContext null
                    memory.put(clean, bmp)
                    writeDisk(dir, file, bytes)
                    bmp
                }
                clean.startsWith("https://") -> {
                    val dir = File(context.applicationContext.cacheDir, "covers")
                    val file = File(dir, hashKey(clean))
                    readDisk(file)?.let { bmp ->
                        memory.put(clean, bmp)
                        return@withContext bmp
                    }
                    if (!app.duet.mobile.settings.AppSettingsStore.loaded.value ||
                        app.duet.mobile.settings.AppSettingsStore.state.value.offlineMode) return@withContext null
                    val bytes = download(clean) ?: return@withContext null
                    val bmp = decodeBounded(bytes) ?: return@withContext null
                    memory.put(clean, bmp)
                    writeDisk(dir, file, bytes)
                    bmp
                }
                else -> null
            }
        }
    }

    private fun readLocalImage(file: File): Bitmap? {
        if (!file.isFile) return null
        val bytes = runCatching { file.inputStream().use { it.readBounded(MAX_SINGLE_BYTES) } }.getOrNull() ?: return null
        return decodeBounded(bytes)
    }

    internal fun hashKey(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') } + ".img"
    }

    private fun readDisk(file: File): Bitmap? {
        if (!file.isFile) return null
        val bytes = runCatching { file.inputStream().use { it.readBounded(MAX_SINGLE_BYTES) } }.getOrNull() ?: return null
        val bmp = decodeBounded(bytes)
        if (bmp != null) {
            runCatching { file.setLastModified(System.currentTimeMillis()) }
        } else {
            runCatching { file.delete() }
        }
        return bmp
    }

    private fun writeDisk(dir: File, file: File, bytes: ByteArray) {
        synchronized(diskLock) {
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, file.name + ".tmp")
                FileOutputStream(tmp).use { it.write(bytes) }
                if (!tmp.renameTo(file)) tmp.delete()
                trimDiskLocked(dir)
                diskRevision.value++
            }
        }
    }

    private fun trimDiskLocked(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        val limit = maxDiskBytes
        if (total <= limit) return
        val sorted = files.sortedBy { it.lastModified() }
        val target = (limit * 8L) / 10L
        for (old in sorted) {
            if (total <= target) break
            val size = old.length()
            if (old.delete()) total -= size
        }
    }

    internal fun resolveHttpsRedirect(currentUrl: String, location: String?): String? {
        val raw = location?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val resolved = URI(currentUrl).resolve(raw)
            if (resolved.scheme.equals("https", ignoreCase = true) &&
                !resolved.host.isNullOrBlank() &&
                resolved.rawUserInfo == null
            ) {
                resolved.toASCIIString()
            } else null
        }.getOrNull()
    }

    private fun download(url: String): ByteArray? {
        var currentUrl = url
        for (hop in 0..3) {
            val conn = runCatching { URL(currentUrl).openConnection() as HttpURLConnection }.getOrNull() ?: return null
            var nextUrl: String? = null
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8_000
                conn.readTimeout = 10_000
                conn.requestMethod = "GET"
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    nextUrl = resolveHttpsRedirect(currentUrl, conn.getHeaderField("Location"))
                    if (nextUrl == null) return null
                } else if (code in 200..299) {
                    return conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_SINGLE_BYTES) return null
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
            currentUrl = nextUrl ?: return null
        }
        return null
    }

    private fun decodeBounded(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxDim <= 0) return null
        var sample = 1
        while (maxDim / (sample * 2) >= 400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()
}
