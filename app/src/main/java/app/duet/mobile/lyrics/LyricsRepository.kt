package app.duet.mobile.lyrics

import android.content.Context
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.effectiveOfflineMode
import app.duet.mobile.sources.Sources
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Multi-source lyrics resolver with an in-memory LRU cache:
 * - Yandex tracks: Yandex LRC -> LRCLIB synced -> Yandex plain -> LRCLIB plain.
 * - VK tracks: Yandex twin LRC (if Yandex connected) -> LRCLIB synced -> VK plain -> Yandex/LRCLIB plain.
 */
internal class LyricsRepository(
    private val fetchYandexLyrics: suspend (trackId: String) -> TrackLyrics?,
    private val fetchVkLyrics: suspend (trackId: String) -> TrackLyrics?,
    private val findYandexTwinId: suspend (track: Track) -> String?,
    private val fetchLrclib: suspend (artist: String, title: String, durationMs: Long) -> TrackLyrics?,
    private val isYandexConnected: () -> Boolean,
    private val isVkConnected: () -> Boolean,
    private val readOfflineLyrics: (trackKey: String) -> TrackLyrics? = { null },
    private val readLocalSidecarLrc: suspend (trackId: String) -> TrackLyrics? = { null },
    private val isOfflineMode: () -> Boolean = { false }
) {
    private val cache: MutableMap<String, TrackLyrics?> = Collections.synchronizedMap(
        object : LinkedHashMap<String, TrackLyrics?>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackLyrics?>?): Boolean =
                size > 60
        }
    )

    suspend fun load(track: Track, force: Boolean = false): TrackLyrics? {
        if (!force && cache.containsKey(track.key)) {
            return cache[track.key]
        }
        val resolved = resolve(track)
        if (resolved != null) cache[track.key] = resolved else cache.remove(track.key)
        return resolved
    }

    fun clear() {
        cache.clear()
    }

    private suspend fun resolve(track: Track): TrackLyrics? {
        // Offline-saved lyrics take priority so airplane mode always has lyrics immediately.
        readOfflineLyrics(track.key)?.let { return it }

        var plainFallback: TrackLyrics? = null
        var sessionFailure: app.duet.mobile.sources.SessionExpiredError? = null
        suspend fun yandex(id: String): TrackLyrics? = try {
            fetchYandexLyrics(id)
        } catch (e: app.duet.mobile.sources.SessionExpiredError) {
            sessionFailure = e
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        when (track.source) {
            Source.LOCAL -> {
                safeCall { readLocalSidecarLrc(track.id) }?.let { return it }
                if (isOfflineMode()) return null
                return safeCall { fetchLrclib(track.artist, track.title, track.duration) }
            }

            Source.YANDEX -> {
                if (isOfflineMode()) return null
                if (isYandexConnected()) {
                    val ya = yandex(track.id)
                    if (ya != null) {
                        if (ya.synced) return ya
                        plainFallback = ya
                    }
                }
                val lrc = safeCall { fetchLrclib(track.artist, track.title, track.duration) }
                if (lrc != null) {
                    if (lrc.synced) return lrc
                    if (plainFallback == null) plainFallback = lrc
                }
                return plainFallback ?: sessionFailure?.let { throw it }
            }

            Source.VK -> {
                if (isOfflineMode()) return null
                // First try Yandex twin for synced LRC (same trick as Windows Duet).
                if (isYandexConnected()) {
                    val twinId = safeCall { findYandexTwinId(track) }
                    if (!twinId.isNullOrBlank()) {
                        val ya = yandex(twinId)
                        if (ya != null) {
                            if (ya.synced) return ya
                            plainFallback = ya
                        }
                    }
                }
                // Next try LRCLIB so VK tracks can still get synced lyrics when Yandex lacks them.
                val lrc = safeCall { fetchLrclib(track.artist, track.title, track.duration) }
                if (lrc != null && lrc.synced) return lrc

                // Native VK plain lyrics if available.
                if (isVkConnected()) {
                    val vk = safeCall { fetchVkLyrics(track.id) }
                    if (vk != null) return vk
                }
                return plainFallback ?: lrc ?: sessionFailure?.let { throw it }
            }
        }
    }

    private suspend fun <T> safeCall(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        @Volatile private var appContext: Context? = null

        fun init(context: Context) {
            appContext = context.applicationContext
        }

        val default: LyricsRepository by lazy {
            LyricsRepository(
                fetchYandexLyrics = { id -> Sources.yandex.lyrics(id) },
                fetchVkLyrics = { id -> Sources.vk.lyrics(id) },
                findYandexTwinId = { track -> Sources.findTwinInService(track, Source.YANDEX)?.id },
                fetchLrclib = { artist, title, dur ->
                    withContext(Dispatchers.IO) { LrclibClient.fetch(artist, title, dur) }
                },
                isYandexConnected = { Sources.yandex.isConnected() },
                isVkConnected = { Sources.vk.isConnected() },
                readOfflineLyrics = { trackKey -> DownloadManager.readOfflineLyrics(trackKey) },
                readLocalSidecarLrc = { trackId ->
                    val ctx = appContext
                    if (ctx == null) null else withContext(Dispatchers.IO) {
                        val raw = LocalAudioManager.readSidecarLrc(ctx, trackId) ?: return@withContext null
                        val lines = parseLrc(raw)
                        if (lines.isNotEmpty()) {
                            TrackLyrics(text = raw, lines = lines, source = LyricsSource.LOCAL)
                        } else if (raw.isNotBlank()) {
                            TrackLyrics(text = raw.trim(), lines = emptyList(), source = LyricsSource.LOCAL)
                        } else null
                    }
                },
                isOfflineMode = {
                    val s = AppSettingsStore.state.value
                    effectiveOfflineMode(s.offlineMode, s.autoOfflineOnNoNetwork, NetworkMonitor.status.value.isOnline)
                }
            )
        }
    }
}
