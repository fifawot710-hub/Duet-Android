package app.duet.mobile.playback

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveFeedbackEvent
import app.duet.mobile.core.WaveMode
import app.duet.mobile.core.weave
import app.duet.mobile.queue.fullId
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal data class WaveStatus(
    val active: Boolean = false,
    val mode: WaveMode = WaveMode.ALL,
    val loading: Boolean = false,
    val error: String? = null,
    val seedTrackKey: String? = null,
    val seedLabel: String? = null
)

/**
 * Endless "Моя волна" & track-seeded radio orchestrator shared by PlaybackService and unit tests.
 * Supports Yandex, VK, or mixed (interleaved) mode, single-track radio, deduplication,
 * Yandex rotor feedback, and signals when the queue needs refilling.
 */
internal class WaveEngine(
    private val connectedServices: () -> Set<Source>,
    private val fetchYandex: suspend (afterId: String?) -> List<Track>,
    private val fetchVk: suspend () -> List<Track>,
    private val sendYandexFeedback: suspend (WaveFeedbackEvent, String?, Int?) -> Unit,
    private val fetchYandexTrackWave: suspend (seedId: String, afterId: String?) -> List<Track> = { _, _ -> emptyList() },
    private val fetchVkTrackWave: suspend (seedId: String, afterId: String?) -> List<Track> = { _, _ -> emptyList() },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val refillThreshold: Int = 3,
    private val maxSeen: Int = 500
) {
    var status: WaveStatus = WaveStatus()
        private set

    private val seenKeys = LinkedHashSet<String>()
    private var seedTrack: Track? = null
    private var lastYandexId: String? = null
    private var lastVkId: String? = null
    private var activeYandexTrackId: String? = null
    private var playing = false
    private var startedAt: Long? = null
    private var accumulatedMs = 0L

    fun onPlayingChanged(isPlaying: Boolean) {
        if (playing == isPlaying) return
        val now = nowMs()
        startedAt?.let { accumulatedMs += (now - it).coerceAtLeast(0L) }
        playing = isPlaying
        startedAt = if (playing && activeYandexTrackId != null) now else null
    }

    fun needsRefill(currentIndex: Int, itemCount: Int): Boolean {
        if (!status.active || status.loading || itemCount <= 0) return false
        val remaining = itemCount - 1 - currentIndex
        return remaining <= refillThreshold
    }

    suspend fun start(mode: WaveMode): List<Track> {
        val services = mode.services(connectedServices())
        if (services.isEmpty()) {
            val msg = when (mode) {
                WaveMode.YANDEX -> "Войдите в Яндекс Музыку в «Настройках → Аккаунты»"
                WaveMode.VK -> "Войдите в VK в «Настройках → Аккаунты»"
                WaveMode.ALL -> "Подключите Яндекс или VK в «Настройках → Аккаунты»"
            }
            status = WaveStatus(active = false, mode = mode, loading = false, error = msg)
            throw IOException(msg)
        }

        seenKeys.clear()
        seedTrack = null
        lastYandexId = null
        lastVkId = null
        activeYandexTrackId = null
        startedAt = null
        accumulatedMs = 0L
        status = WaveStatus(active = false, mode = mode, loading = true, error = null)

        val tracks = try {
            fetchBatch(services)
        } catch (e: CancellationException) {
            status = status.copy(loading = false)
            throw e
        } catch (e: Exception) {
            status = WaveStatus(active = false, mode = mode, loading = false, error = e.message ?: "Не удалось запустить волну")
            throw e
        }

        if (tracks.isEmpty()) {
            val msg = "Не удалось получить треки волны"
            status = WaveStatus(active = false, mode = mode, loading = false, error = msg)
            throw IOException(msg)
        }

        status = WaveStatus(active = true, mode = mode, loading = false, error = null)
        if (tracks.any { it.source == Source.YANDEX }) {
            runCatching { sendYandexFeedback(WaveFeedbackEvent.RADIO_STARTED, null, null) }
        }
        return tracks
    }

    /**
     * Start an infinite radio station seeded from a single track (Yandex `track:<id>` or VK `audio.getRecommendations`).
     * Returns only the recommended follow-up tracks (excluding the seed itself).
     */
    suspend fun startTrackWave(seed: Track): List<Track> {
        val mode = if (seed.source == Source.YANDEX) WaveMode.YANDEX else WaveMode.VK
        val label = listOf(seed.artist.trim(), seed.title.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" — ")
            .ifEmpty { seed.title }

        if (seed.source !in connectedServices()) {
            val msg = "Войдите в ${seed.source.label} в «Настройках → Аккаунты»"
            status = WaveStatus(active = false, mode = mode, loading = false, error = msg)
            throw IOException(msg)
        }

        seenKeys.clear()
        seenKeys.add(seed.key)
        seedTrack = seed
        lastYandexId = if (seed.source == Source.YANDEX) seed.id else null
        lastVkId = if (seed.source == Source.VK) seed.id else null
        activeYandexTrackId = null
        startedAt = null
        accumulatedMs = 0L
        status = WaveStatus(
            active = false,
            mode = mode,
            loading = true,
            error = null,
            seedTrackKey = seed.key,
            seedLabel = label
        )

        val tracks = try {
            fetchBatch(listOf(seed.source))
        } catch (e: CancellationException) {
            status = status.copy(loading = false)
            throw e
        } catch (e: Exception) {
            seedTrack = null
            status = WaveStatus(active = false, mode = mode, loading = false, error = e.message ?: "Не удалось запустить волну по треку")
            throw e
        }

        if (tracks.isEmpty()) {
            seedTrack = null
            val msg = "Не удалось подобрать похожие треки"
            status = WaveStatus(active = false, mode = mode, loading = false, error = msg)
            throw IOException(msg)
        }

        status = WaveStatus(
            active = true,
            mode = mode,
            loading = false,
            error = null,
            seedTrackKey = seed.key,
            seedLabel = label
        )
        if (seed.source == Source.YANDEX) {
            runCatching { sendYandexFeedback(WaveFeedbackEvent.RADIO_STARTED, seed.id, null) }
        }
        return tracks
    }

    suspend fun fetchMore(): List<Track> {
        if (!status.active || status.loading) return emptyList()
        val services = status.mode.services(connectedServices())
        if (services.isEmpty()) {
            stop()
            return emptyList()
        }
        status = status.copy(loading = true, error = null)
        return try {
            val fresh = fetchBatch(services)
            status = status.copy(loading = false)
            fresh
        } catch (e: CancellationException) {
            status = status.copy(loading = false)
            throw e
        } catch (e: Exception) {
            status = status.copy(loading = false, error = e.message)
            emptyList()
        }
    }

    fun onTuningChanged() {
        lastYandexId = null
    }

    suspend fun onTrackTransition(newMediaId: String?, autoEnded: Boolean) {
        if (!status.active) return
        val nextYandexId = newMediaId?.let { fullId(it) }
        val prevId = activeYandexTrackId
        if (prevId != null && prevId == nextYandexId && !autoEnded) return
        // Commit the new clock before network I/O: a pause or another skip may arrive while suspended.
        val now = nowMs()
        val elapsed = accumulatedMs + (startedAt?.let { (now - it).coerceAtLeast(0L) } ?: 0L)
        activeYandexTrackId = nextYandexId
        accumulatedMs = 0L
        startedAt = if (playing && nextYandexId != null) now else null
        if (prevId != null) {
            val event = if (autoEnded) WaveFeedbackEvent.TRACK_FINISHED else WaveFeedbackEvent.SKIP
            runCatching { sendYandexFeedback(event, prevId, (elapsed / 1000L).toInt()) }
        }
        if (nextYandexId != null && activeYandexTrackId == nextYandexId) {
            runCatching { sendYandexFeedback(WaveFeedbackEvent.TRACK_STARTED, nextYandexId, null) }
        }
    }

    fun onServiceDisconnected(service: Source) {
        if (!status.active) return
        val remaining = status.mode.services(connectedServices() - service)
        if (remaining.isEmpty()) stop()
    }

    fun stop() {
        seedTrack = null
        lastVkId = null
        activeYandexTrackId = null
        startedAt = null
        accumulatedMs = 0L
        status = status.copy(active = false, loading = false, error = null, seedTrackKey = null, seedLabel = null)
    }

    private suspend fun fetchBatch(services: List<Source>): List<Track> = coroutineScope {
        val seed = seedTrack
        val yaDeferred = if (Source.YANDEX in services) async {
            runCatching {
                if (seed != null && seed.source == Source.YANDEX) fetchYandexTrackWave(seed.id, lastYandexId)
                else fetchYandex(lastYandexId)
            }
        } else null
        val vkDeferred = if (Source.VK in services) async {
            runCatching {
                if (seed != null && seed.source == Source.VK) fetchVkTrackWave(seed.id, lastVkId)
                else fetchVk()
            }
        } else null

        val yaResult = yaDeferred?.await()
        val vkResult = vkDeferred?.await()

        val yaTracks = yaResult?.getOrNull().orEmpty().filter { it.available }
        val vkTracks = vkResult?.getOrNull().orEmpty().filter { it.available }

        if (yaTracks.isEmpty() && vkTracks.isEmpty()) {
            val err = yaResult?.exceptionOrNull() ?: vkResult?.exceptionOrNull()
            if (err != null) throw err
            return@coroutineScope emptyList()
        }

        yaTracks.lastOrNull()?.let { lastYandexId = it.id }
        vkTracks.lastOrNull()?.let { lastVkId = it.id }

        val freshYa = yaTracks.filter { seenKeys.add(it.key) }
        val freshVk = vkTracks.filter { seenKeys.add(it.key) }
        trimSeen()

        val mergedFresh = when {
            freshYa.isNotEmpty() && freshVk.isNotEmpty() -> weave(freshYa, freshVk)
            freshYa.isNotEmpty() -> freshYa
            else -> freshVk
        }
        if (mergedFresh.isNotEmpty()) return@coroutineScope mergedFresh

        // If every single track was already seen in a small pool, return the raw batch so radio doesn't stall.
        when {
            yaTracks.isNotEmpty() && vkTracks.isNotEmpty() -> weave(yaTracks, vkTracks)
            yaTracks.isNotEmpty() -> yaTracks
            else -> vkTracks
        }
    }

    private fun trimSeen() {
        while (seenKeys.size > maxSeen) {
            val first = seenKeys.iterator().next()
            seenKeys.remove(first)
        }
    }
}
