package app.duet.mobile.playback

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Source
import app.duet.mobile.queue.AudioFormat
import app.duet.mobile.queue.QueueSource
import app.duet.mobile.queue.itemService
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Called on the Media3 loader thread for each open, including retries and range requests.
 * Only a stable key goes to the queue. No playback URL is written to the library.
 *
 * Supports one-shot in-memory prefetching for the next track so track transitions do not
 * wait for API round-trips, while retries or subsequent opens always resolve a fresh URL.
 */
class StreamCatalog(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val prefetchTtlMs: Long = PREFETCH_TTL_MS,
    // Only the app's local library/download index can supply device addresses.
    private val deviceUri: (String) -> String? = { null },
    private val fallbackDeviceUri: (String) -> String? = { null },
    private val resolve: (String) -> String?
) {
    constructor(resolve: (String) -> String?) : this(resolve = resolve, deviceUri = { null })
    private class Prefetched(val url: String, val storedAtMs: Long)
    private val prefetched = ConcurrentHashMap<String, Prefetched>()

    @Throws(IOException::class)
    fun onOpen(address: String): String {
        if (!address.startsWith("duet:")) return address // also includes HLS relative chunks resolved by Media3
        val key = address.removePrefix("duet://")
        if (address != "duet://$key" || !KEY.matches(key)) throw IOException("Invalid media key")
        val cached = prefetched.remove(key)
        fun validateDevice(target: String): String {
            val uri = runCatching { URI(target) }.getOrNull()
            val valid = when (uri?.scheme) {
                "content" -> !uri.rawAuthority.isNullOrBlank() && uri.rawUserInfo == null && !uri.rawPath.isNullOrEmpty()
                "file" -> uri.rawAuthority.isNullOrEmpty() && uri.path?.startsWith("/") == true
                else -> false
            }
            if (!valid) throw IOException("Invalid device audio address")
            return target
        }
        deviceUri(key)?.let { return validateDevice(it) }
        if (cached != null && nowMs() - cached.storedAtMs <= prefetchTtlMs) {
            return cached.url
        }
        return try {
            resolveAndValidate(key)
        } catch (e: IOException) {
            fallbackDeviceUri(key)?.let { validateDevice(it) } ?: throw e
        }
    }

    /** Quietly resolve the next track's URL into memory; never throws. */
    fun prefetch(key: String): Boolean {
        if (!KEY.matches(key)) return false
        val existing = prefetched[key]
        val now = nowMs()
        if (existing != null && now - existing.storedAtMs <= prefetchTtlMs) return true
        return try {
            val url = resolveAndValidate(key)
            if (prefetched.size >= MAX_PREFETCHED) {
                val oldest = prefetched.entries.minByOrNull { it.value.storedAtMs }?.key
                if (oldest != null) prefetched.remove(oldest)
            }
            prefetched[key] = Prefetched(url, now)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun invalidate(key: String) {
        prefetched.remove(key)
    }

    fun clearService(service: Source) {
        prefetched.keys.removeAll { itemService(it) == service }
    }

    @Throws(IOException::class)
    private fun resolveAndValidate(key: String): String {
        val target = resolve(key) ?: throw IOException("No stream available for this item")
        val uri = runCatching { URI(target) }.getOrNull()
        if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawFragment != null) throw IOException("Invalid audio endpoint")
        return target
    }

    private companion object {
        val KEY = Regex("[a-z0-9_-]+/[a-zA-Z0-9_-]+")
        const val PREFETCH_TTL_MS = 3 * 60 * 1000L
        const val MAX_PREFETCHED = 4
    }
}

internal fun streamFormat(url: String): AudioFormat {
    val path = URI(url).path.orEmpty().lowercase()
    return if (path.endsWith(".m3u8") || path.endsWith(".m3u")) AudioFormat.HLS else AudioFormat.MP3
}

// Public audio examples from the AndroidX Media demo. Not substitutes for user tracks.
object NetworkDemo {
    val items get() = listOf(
        QueueSource("sample/google", appText(R.string.msg_online_mp3), appText(R.string.msg_google_sample), AudioFormat.MP3),
        QueueSource("sample/apple", appText(R.string.msg_hls_stream), appText(R.string.msg_apple_test_signal), AudioFormat.HLS)
    )
    fun url(key: String) = when (key) {
        "sample/google" -> "https://storage.googleapis.com/exoplayer-test-media-0/play.mp3"
        "sample/apple" -> "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/gear0/prog_index.m3u8"
        else -> null
    }
}
