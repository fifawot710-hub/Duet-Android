package app.duet.mobile.sources.yandex

import app.duet.mobile.appText
import app.duet.mobile.R

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

private val UNCENSOR_NUMERIC_ID = Regex("[0-9]+")

/**
 * Normalize a `list_v2.json` storage template + track ID (+ optional cache-busting `v`)
 * into a strict HTTPS URL. Returns null for malformed or non-HTTPS addresses.
 */
internal fun buildUncensorUrl(rawTemplate: String?, trackId: String, version: String? = null): String? {
    val cleanId = trackId.trim()
    if (!UNCENSOR_NUMERIC_ID.matches(cleanId)) return null
    val tpl = rawTemplate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val replaced = if (tpl.contains("%%")) tpl.replace("%%", cleanId) else "${tpl.trimEnd('/')}/$cleanId"
    val withScheme = when {
        replaced.startsWith("https://", ignoreCase = true) -> replaced
        replaced.startsWith("http://", ignoreCase = true) -> return null
        replaced.startsWith("//") -> "https:$replaced"
        else -> "https://$replaced"
    }
    val withVersion = if (!version.isNullOrBlank() && UNCENSOR_NUMERIC_ID.matches(version.trim())) {
        val sep = if ('?' in withScheme) "&" else "?"
        "$withScheme${sep}v=${version.trim()}"
    } else withScheme

    return runCatching {
        val uri = URI(withVersion)
        if (uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null &&
            uri.port in listOf(-1, 443) &&
            !withVersion.contains(' ')
        ) withVersion else null
    }.getOrNull()
}

/**
 * Parse FkCensorData `list_v2.json` (`sources[].tracksStorages[]`) into `yandexTrackId -> httpsUrl`.
 */
internal fun parseFkCensorListV2(jsonText: String): Map<String, String> {
    val root = JSONObject(jsonText)
    val sources = root.optJSONArray("sources") ?: return emptyMap()
    val out = HashMap<String, String>(2048)
    for (sIdx in 0 until sources.length()) {
        val sourceObj = sources.optJSONObject(sIdx) ?: continue
        val storages = sourceObj.optJSONArray("tracksStorages") ?: continue
        for (stIdx in 0 until storages.length()) {
            val storage = storages.optJSONObject(stIdx) ?: continue
            val template = storage.optString("urlTemplate", "").takeIf { it.isNotBlank() } ?: continue
            val ids: JSONArray = storage.optJSONArray("trackIds") ?: continue
            for (i in 0 until ids.length()) {
                val entry = ids.opt(i) ?: continue
                var trackId = ""
                var version: String? = null
                when (entry) {
                    is JSONObject -> {
                        val rawId = entry.opt("id")
                        trackId = if (rawId == null || rawId === JSONObject.NULL) "" else rawId.toString()
                        val rawV = entry.opt("v")
                        version = if (rawV == null || rawV === JSONObject.NULL) null else rawV.toString()
                    }
                    is Number, is String -> {
                        trackId = entry.toString()
                    }
                }
                val url = buildUncensorUrl(template, trackId, version) ?: continue
                out[trackId.trim()] = url
            }
        }
    }
    return out
}

internal sealed class UncensorFetchOutcome {
    data object NotModified : UncensorFetchOutcome()
    class Updated(val body: String, val etag: String?) : UncensorFetchOutcome()
    data object Failed : UncensorFetchOutcome()
}

/**
 * Auto-updating local cache for `fcensor-data/FkCensorData` (`list_v2.json`).
 * - Loads instantly from disk on startup.
 * - Refreshes quietly over HTTPS every 6 hours using ETag (`If-None-Match`).
 * - Sends zero Yandex/VK credentials.
 * - Tracks per-session playback failures so any broken mirror immediately falls back to official Yandex.
 */
internal class UncensorCatalog(
    cacheDirectory: File,
    private val indexUrl: String = DEFAULT_INDEX_URL,
    private val refreshIntervalMs: Long = DEFAULT_REFRESH_INTERVAL_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val parse: (String) -> Map<String, String> = ::parseFkCensorListV2,
    private val fetchRemote: (url: String, etag: String?) -> UncensorFetchOutcome = ::defaultFetch
) {
    private val dir = File(cacheDirectory, "uncensor")
    private val dataFile = File(dir, "list_v2.json")
    private val metaFile = File(dir, "meta.bin")
    private val ioLock = Any()

    @Volatile private var currentUrl: String = indexUrl
    @Volatile var enabled: Boolean = true
    @Volatile private var entries: Map<String, String> = emptyMap()
    @Volatile var lastCheckedMs: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set
    private val failedIds = ConcurrentHashMap.newKeySet<String>()

    fun currentIndexUrl(): String = currentUrl

    fun size(): Int = entries.size

    fun has(trackId: String): Boolean = enabled && trackId !in failedIds && entries.containsKey(trackId)

    fun urlFor(trackId: String): String? {
        if (!enabled || trackId in failedIds) return null
        return entries[trackId]
    }

    /** Change source URL (strict HTTPS only); returns true when URL actually changed. */
    fun setSourceUrl(newUrl: String): Boolean {
        val clean = newUrl.trim()
        if (!clean.startsWith("https://", ignoreCase = true) || clean.contains(' ')) return false
        synchronized(ioLock) {
            if (clean == currentUrl) return false
            currentUrl = clean
            failedIds.clear()
            lastError = null
            runCatching { metaFile.delete() }
            return true
        }
    }

    /** Bypass uncensoring for this track ID for the rest of the session so retry falls back to Yandex. */
    fun markFailed(trackId: String) {
        if (trackId.isNotBlank()) failedIds.add(trackId)
    }

    /** Load cached index from disk (if present) and refresh in place when stale. Call on Dispatchers.IO. */
    fun loadAndRefreshIfStale(force: Boolean = false) {
        synchronized(ioLock) {
            val meta = readMetaLocked()
            if (meta != null && meta.fetchedAtMs > 0L) lastCheckedMs = meta.fetchedAtMs
            if (entries.isEmpty() && dataFile.isFile) {
                runCatching {
                    val cached = parse(dataFile.readText(Charsets.UTF_8))
                    if (cached.isNotEmpty()) entries = cached
                }.onFailure {
                    runCatching { dataFile.delete() }
                }
            }
            if (!enabled && !force) return
            val now = nowMs()
            val stale = force || entries.isEmpty() || meta == null || (now - meta.fetchedAtMs) >= refreshIntervalMs
            if (!stale) return

            val etagToSend = if (entries.isNotEmpty() && !force) meta?.etag else null
            when (val outcome = runCatching { fetchRemote(currentUrl, etagToSend) }.getOrDefault(UncensorFetchOutcome.Failed)) {
                is UncensorFetchOutcome.NotModified -> {
                    lastCheckedMs = now
                    lastError = null
                    writeMetaLocked(Meta(fetchedAtMs = now, etag = etagToSend))
                }
                is UncensorFetchOutcome.Updated -> {
                    val parsed = runCatching { parse(outcome.body) }.getOrDefault(emptyMap())
                    if (parsed.isNotEmpty()) {
                        entries = parsed
                        failedIds.clear()
                        lastCheckedMs = now
                        lastError = null
                        writeDataLocked(outcome.body)
                        writeMetaLocked(Meta(fetchedAtMs = now, etag = outcome.etag))
                    } else if (force) {
                        lastError = appText(R.string.msg_database_empty_or_unsupported)
                    }
                }
                UncensorFetchOutcome.Failed -> {
                    if (force || entries.isEmpty()) {
                        lastError = appText(R.string.msg_couldn_t_load_database_check_your)
                    }
                }
            }
        }
    }

    private data class Meta(val fetchedAtMs: Long, val etag: String?)

    private fun readMetaLocked(): Meta? {
        if (!metaFile.isFile) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(metaFile))).use { input ->
                val ver = input.readInt()
                if (ver != META_VERSION) return@use null
                val ts = input.readLong()
                val etag = input.readUTF().ifEmpty { null }
                Meta(ts, etag)
            }
        }.getOrNull()
    }

    private fun writeMetaLocked(meta: Meta) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "${metaFile.name}.tmp")
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                out.writeInt(META_VERSION)
                out.writeLong(meta.fetchedAtMs)
                out.writeUTF(meta.etag.orEmpty())
                out.flush()
            }
            moveAtomically(tmp, metaFile)
        }
    }

    private fun writeDataLocked(body: String) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "${dataFile.name}.tmp")
            tmp.writeText(body, Charsets.UTF_8)
            moveAtomically(tmp, dataFile)
        }
    }

    private fun moveAtomically(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val DEFAULT_INDEX_URL = "https://raw.githubusercontent.com/fcensor-data/FkCensorData/main/list_v2.json"
        private const val DEFAULT_REFRESH_INTERVAL_MS = 6L * 60L * 60L * 1000L
        private const val MAX_INDEX_BYTES = 5 * 1024 * 1024
        private const val META_VERSION = 1

        private fun defaultFetch(url: String, etag: String?): UncensorFetchOutcome {
            if (!url.startsWith("https://")) return UncensorFetchOutcome.Failed
            val conn = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull()
                ?: return UncensorFetchOutcome.Failed
            return try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8_000
                conn.readTimeout = 15_000
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "DuetAndroid")
                conn.setRequestProperty("Accept", "application/json")
                if (!etag.isNullOrBlank()) conn.setRequestProperty("If-None-Match", etag)
                when (val code = conn.responseCode) {
                    304 -> UncensorFetchOutcome.NotModified
                    in 200..299 -> {
                        val newEtag = conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }
                        val body = conn.inputStream.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_INDEX_BYTES) return UncensorFetchOutcome.Failed
                                out.write(buf, 0, n)
                            }
                            out.toString("UTF-8")
                        }
                        UncensorFetchOutcome.Updated(body, newEtag)
                    }
                    else -> UncensorFetchOutcome.Failed
                }
            } catch (_: Exception) {
                UncensorFetchOutcome.Failed
            } finally {
                conn.disconnect()
            }
        }
    }
}
