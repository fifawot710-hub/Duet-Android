package app.duet.mobile.downloads

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.DownloadDao
import app.duet.mobile.database.DownloadedTrackRow
import app.duet.mobile.database.LibraryDatabase
import app.duet.mobile.diagnostics.DiagnosticsLog
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.queue.streamSource
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.sources.Sources
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal const val DOWNLOAD_STATUS_QUEUED = "QUEUED"
internal const val DOWNLOAD_STATUS_DOWNLOADING = "DOWNLOADING"
internal const val DOWNLOAD_STATUS_DONE = "DONE"
internal const val DOWNLOAD_STATUS_FAILED = "FAILED"

internal data class DownloadsSnapshot(
    val items: List<DownloadedTrackRow> = emptyList(),
    val progressByTrackKey: Map<String, Float> = emptyMap(),
    val paused: Boolean = false,
    val waitingForWifi: Boolean = false
) {
    val doneItems: List<DownloadedTrackRow> = items.filter { it.status == DOWNLOAD_STATUS_DONE }
    val activeItems: List<DownloadedTrackRow> = items.filter {
        it.status == DOWNLOAD_STATUS_DOWNLOADING || it.status == DOWNLOAD_STATUS_QUEUED
    }
    val failedItems: List<DownloadedTrackRow> = items.filter { it.status == DOWNLOAD_STATUS_FAILED }
    val doneTrackKeys: Set<String> = doneItems.mapTo(HashSet(doneItems.size)) { it.trackKey }
    val doneMediaKeys: Set<String> = doneItems.mapTo(HashSet(doneItems.size)) { it.mediaKey }
    val byTrackKey: Map<String, DownloadedTrackRow> = items.associateBy { it.trackKey }
    val totalBytes: Long = doneItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val doneCount: Int = doneItems.size
    val activeCount: Int = activeItems.size
    val isRunning: Boolean = activeCount > 0 && !paused && !waitingForWifi
}

/**
 * Offline download queue limited to 2 concurrent downloads so VK/Yandex never rate-limit the user.
 * Stores files publicly in `Music/Duet` (via [DuetStorage]) and tracks state durably in Room.
 */
internal object DownloadManager {
    private const val MAX_CONCURRENCY = 2
    private const val PROGRESS_THROTTLE_MS = 250L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val progressMap = ConcurrentHashMap<String, Float>()
    private val completedByMedia = ConcurrentHashMap<String, DownloadedTrackRow>()
    private val completedByTrack = ConcurrentHashMap<String, DownloadedTrackRow>()

    private val _state = MutableStateFlow(DownloadsSnapshot())
    val state: StateFlow<DownloadsSnapshot> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var dao: DownloadDao? = null
    @Volatile private var pausedFlag = false
    @Volatile private var waitingWifiFlag = false
    @Volatile private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        NetworkMonitor.init(app)
        AppSettingsStore.init(app)
        val db = LibraryDatabase.open(app)
        val downloadDao = db.downloads()
        dao = downloadDao
        initialized = true

        scope.launch {
            runCatching { downloadDao.markInterruptedAsFailed() }
            pruneMissingFilesInternal()
            downloadDao.observeAll().collect { rows ->
                syncFastLookup(rows)
                publish(rows)
                maybePump()
            }
        }
        scope.launch {
            NetworkMonitor.status.collect { net ->
                val wifiOnly = AppSettingsStore.state.value.downloadWifiOnly
                if (wifiOnly && !net.isWifi) {
                    if (activeJobs.isNotEmpty() || _state.value.activeCount > 0) {
                        waitingWifiFlag = true
                        cancelRunningJobsOnly()
                        publish()
                    }
                } else if (waitingWifiFlag) {
                    waitingWifiFlag = false
                    publish()
                    maybePump()
                }
            }
        }
        scope.launch {
            AppSettingsStore.state.collect { settings ->
                if (!settings.downloadWifiOnly && waitingWifiFlag) {
                    waitingWifiFlag = false
                    publish()
                    maybePump()
                } else if (settings.downloadWifiOnly && !NetworkMonitor.status.value.isWifi &&
                    (_state.value.activeCount > 0)
                ) {
                    waitingWifiFlag = true
                    cancelRunningJobsOnly()
                    publish()
                }
            }
        }
    }

    fun enqueue(tracks: List<Track>): Int {
        val d = dao ?: return 0
        val candidates = tracks.filter { it.source.isOnlineService && it.available }
        if (candidates.isEmpty()) return 0
        pausedFlag = false
        var addedCount = 0
        val now = System.currentTimeMillis()
        val toInsert = ArrayList<DownloadedTrackRow>()
        val existing = _state.value.byTrackKey

        for (track in candidates) {
            val cur = existing[track.key]
            if (cur != null && (cur.status == DOWNLOAD_STATUS_DONE ||
                    cur.status == DOWNLOAD_STATUS_DOWNLOADING ||
                    cur.status == DOWNLOAD_STATUS_QUEUED)
            ) {
                continue
            }
            val mediaKey = track.streamSource().key
            toInsert.add(
                DownloadedTrackRow(
                    trackKey = track.key,
                    mediaKey = mediaKey,
                    service = track.source.name,
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    durationMs = track.duration.coerceAtLeast(0L),
                    albumId = track.albumId,
                    coverUrl = track.coverUrl,
                    status = DOWNLOAD_STATUS_QUEUED,
                    error = null,
                    addedAtMs = cur?.addedAtMs ?: now,
                    completedAtMs = 0L
                )
            )
            addedCount++
        }

        if (toInsert.isNotEmpty()) {
            scope.launch {
                runCatching { d.upsertAll(toInsert) }
                ensureForegroundService()
                maybePump()
            }
        }
        return addedCount
    }

    fun pauseAll() {
        pausedFlag = true
        cancelRunningJobsOnly()
        val d = dao
        scope.launch {
            if (d != null) {
                for (row in _state.value.items) {
                    if (row.status == DOWNLOAD_STATUS_DOWNLOADING) {
                        runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_QUEUED, null) }
                    }
                }
            }
            publish()
        }
    }

    fun resumeAll() {
        pausedFlag = false
        waitingWifiFlag = AppSettingsStore.state.value.downloadWifiOnly && !NetworkMonitor.status.value.isWifi
        publish()
        if (!waitingWifiFlag) {
            ensureForegroundService()
            maybePump()
        }
    }

    fun retry(trackKey: String) {
        val d = dao ?: return
        pausedFlag = false
        scope.launch {
            runCatching { d.updateStatus(trackKey, DOWNLOAD_STATUS_QUEUED, null) }
            ensureForegroundService()
            maybePump()
        }
    }

    fun retryAllFailed() {
        val d = dao ?: return
        pausedFlag = false
        scope.launch {
            val failed = d.getAll().filter { it.status == DOWNLOAD_STATUS_FAILED }
            for (row in failed) {
                runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_QUEUED, null) }
            }
            if (failed.isNotEmpty()) {
                ensureForegroundService()
                maybePump()
            }
        }
    }

    fun cancelPendingAndFailed() {
        cancelRunningJobsOnly()
        pausedFlag = false
        waitingWifiFlag = false
        val d = dao ?: return
        scope.launch {
            runCatching { d.deletePendingAndFailed() }
            publish()
        }
    }

    fun remove(trackKey: String) {
        activeJobs.remove(trackKey)?.cancel()
        progressMap.remove(trackKey)
        val d = dao ?: return
        val ctx = appContext ?: return
        scope.launch {
            val row = runCatching { d.findByTrackKey(trackKey) }.getOrNull()
            if (row != null) {
                DuetStorage.deleteAudioFile(ctx, row.fileUri)
                DuetStorage.deleteLocalAuxFile(row.coverLocalPath)
                DuetStorage.deleteLocalAuxFile(row.lyricsPath)
            }
            runCatching { d.deleteByTrackKey(trackKey) }
        }
    }

    fun removeAll() {
        cancelRunningJobsOnly()
        pausedFlag = false
        waitingWifiFlag = false
        val d = dao ?: return
        val ctx = appContext ?: return
        scope.launch {
            val all = runCatching { d.getAll() }.getOrDefault(emptyList())
            for (row in all) {
                DuetStorage.deleteAudioFile(ctx, row.fileUri)
                DuetStorage.deleteLocalAuxFile(row.coverLocalPath)
                DuetStorage.deleteLocalAuxFile(row.lyricsPath)
            }
            runCatching { d.deleteAll() }
        }
    }

    fun verifyFilesAsync() {
        scope.launch { pruneMissingFilesInternal() }
    }

    /** Fast lookup used by Media3 resolver on IO thread before touching network. */
    fun resolveOfflineUriBlocking(mediaKey: String): String? {
        val ctx = appContext ?: return null
        val row = completedByMedia[mediaKey]
            ?: dao?.let { runCatching { it.findDoneByMediaKey(mediaKey) }.getOrNull() }
            ?: return null
        if (row.fileUri.isBlank()) return null
        if (DuetStorage.verifyAudioExists(ctx, row.fileUri)) return row.fileUri
        // File was deleted externally from Music/Duet — mark as missing so playback can fall back cleanly.
        completedByMedia.remove(mediaKey)
        completedByTrack.remove(row.trackKey)
        dao?.let { d ->
            scope.launch {
                runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_FAILED, "Файл удалён с устройства") }
            }
        }
        return null
    }

    fun isMediaDownloaded(mediaKey: String): Boolean = completedByMedia.containsKey(mediaKey)

    fun offlineCoverForMediaKey(mediaKey: String): String? =
        completedByMedia[mediaKey]?.coverLocalPath?.let(DuetStorage::normalizeFileUri)

    fun offlineCoverForTrackKey(trackKey: String): String? =
        completedByTrack[trackKey]?.coverLocalPath?.let(DuetStorage::normalizeFileUri)

    fun readOfflineLyrics(trackKey: String): TrackLyrics? {
        val row = completedByTrack[trackKey] ?: return null
        return DuetStorage.readOfflineLyrics(row.lyricsPath)
    }

    fun downloadedAsTracks(): List<Track> = _state.value.doneItems.mapNotNull { row ->
        val src = runCatching { Source.valueOf(row.service) }.getOrNull() ?: return@mapNotNull null
        val normalizedCover = completedByTrack[row.trackKey]?.coverLocalPath?.let(DuetStorage::normalizeFileUri)
            ?: row.coverLocalPath?.let(DuetStorage::normalizeFileUri)
            ?: row.coverUrl
        runCatching {
            Track(
                source = src,
                id = row.trackId,
                title = row.title,
                artist = row.artist,
                duration = row.durationMs,
                albumId = row.albumId,
                available = true,
                coverUrl = normalizedCover,
                localUri = row.fileUri.takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    private fun syncFastLookup(rows: List<DownloadedTrackRow>) {
        val validMedia = HashSet<String>()
        val validTrack = HashSet<String>()
        for (row in rows) {
            if (row.status == DOWNLOAD_STATUS_DONE && row.fileUri.isNotBlank()) {
                val normalizedCover = row.coverLocalPath?.let { raw ->
                    val path = DuetStorage.filePathFromFileUri(raw)
                    if (path != null && File(path).let { it.isFile && it.length() > 0L }) {
                        DuetStorage.normalizeFileUri(raw)
                    } else null
                }
                val normalizedRow = if (normalizedCover != row.coverLocalPath) {
                    row.copy(coverLocalPath = normalizedCover)
                } else row
                completedByMedia[row.mediaKey] = normalizedRow
                completedByTrack[row.trackKey] = normalizedRow
                validMedia.add(row.mediaKey)
                validTrack.add(row.trackKey)
            }
        }
        completedByMedia.keys.retainAll(validMedia)
        completedByTrack.keys.retainAll(validTrack)
    }

    private fun publish(items: List<DownloadedTrackRow> = _state.value.items) {
        _state.value = DownloadsSnapshot(
            items = items,
            progressByTrackKey = HashMap(progressMap),
            paused = pausedFlag,
            waitingForWifi = waitingWifiFlag
        )
    }

    private fun cancelRunningJobsOnly() {
        val keys = activeJobs.keys.toList()
        for (k in keys) {
            activeJobs.remove(k)?.cancel()
            progressMap.remove(k)
        }
    }

    @Synchronized
    private fun maybePump() {
        val d = dao ?: return
        if (pausedFlag) return
        val settings = AppSettingsStore.state.value
        val net = NetworkMonitor.status.value
        val queued = _state.value.items.filter { it.status == DOWNLOAD_STATUS_QUEUED }
        if (queued.isEmpty()) return

        if (settings.downloadWifiOnly && !net.isWifi) {
            if (!waitingWifiFlag) {
                waitingWifiFlag = true
                publish()
            }
            return
        }
        if (waitingWifiFlag) {
            waitingWifiFlag = false
            publish()
        }

        val slots = MAX_CONCURRENCY - activeJobs.size
        if (slots <= 0) return

        var startedAny = false
        for (row in queued) {
            if (activeJobs.size >= MAX_CONCURRENCY) break
            if (activeJobs.containsKey(row.trackKey)) continue
            val job = scope.launch {
                try {
                    runOne(row, d)
                } finally {
                    activeJobs.remove(row.trackKey)
                    progressMap.remove(row.trackKey)
                    publish()
                    maybePump()
                }
            }
            activeJobs[row.trackKey] = job
            startedAny = true
        }
        if (startedAny) ensureForegroundService()
    }

    private suspend fun runOne(row: DownloadedTrackRow, d: DownloadDao) {
        val ctx = appContext ?: return
        val service = runCatching { Source.valueOf(row.service) }.getOrNull() ?: return
        var tempFile: File? = null
        try {
            if (!DuetStorage.hasEnoughStorage(ctx)) {
                throw IOException("Недостаточно свободного места (< 150 МБ)")
            }
            d.updateStatus(row.trackKey, DOWNLOAD_STATUS_DOWNLOADING, null)
            progressMap[row.trackKey] = 0f
            publish()

            val streamUrl = Sources.resolveStream(service, row.trackId)
            val tmpDir = File(ctx.cacheDir, "dl_tmp").apply { mkdirs() }
            val tmp = File(tmpDir, "${System.nanoTime()}.part")
            tempFile = tmp

            var lastReportMs = 0L
            val extension: String

            if (VkHlsDownloader.isHlsUrl(streamUrl)) {
                val result = BufferedOutputStream(FileOutputStream(tmp), 32_768).use { out ->
                    VkHlsDownloader.downloadToStream(
                        playlistUrl = streamUrl,
                        output = out,
                        isCancelled = { pausedFlag || waitingWifiFlag || !activeJobs.containsKey(row.trackKey) },
                        onProgress = { frac, _ ->
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= PROGRESS_THROTTLE_MS) {
                                lastReportMs = now
                                progressMap[row.trackKey] = frac.coerceIn(0f, 0.99f)
                                publish()
                            }
                        }
                    )
                }
                extension = result.extension
            } else {
                extension = downloadDirectHttp(
                    url = streamUrl,
                    targetFile = tmp,
                    isCancelled = { pausedFlag || waitingWifiFlag || !activeJobs.containsKey(row.trackKey) },
                    onProgress = { frac ->
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= PROGRESS_THROTTLE_MS) {
                            lastReportMs = now
                            progressMap[row.trackKey] = frac.coerceIn(0f, 0.99f)
                            publish()
                        }
                    }
                )
            }

            val fileName = DuetStorage.buildDownloadFileName(row.artist, row.title, row.trackId, extension)
            val published = DuetStorage.publishToMusicDuet(
                context = ctx,
                service = service,
                fileName = fileName,
                extension = extension,
                title = row.title,
                artist = row.artist,
                durationMs = row.durationMs,
                tempFile = tmp
            )

            // Save offline cover & lyrics so airplane mode keeps artwork and synced karaoke lyrics.
            val localCover = DuetStorage.saveOfflineCover(ctx, row.trackKey, row.coverUrl)
            val trackObj = runCatching {
                Track(service, row.trackId, row.title, row.artist, row.durationMs, row.albumId, true, row.coverUrl)
            }.getOrNull()
            val localLyrics = trackObj?.let { t ->
                runCatching { LyricsRepository.default.load(t) }.getOrNull()
                    ?.let { DuetStorage.saveOfflineLyrics(ctx, row.trackKey, it) }
            }

            val completed = row.copy(
                coverLocalPath = localCover,
                lyricsPath = localLyrics,
                fileUri = published.fileUri,
                relativePath = published.relativePath,
                sizeBytes = published.sizeBytes,
                status = DOWNLOAD_STATUS_DONE,
                error = null,
                completedAtMs = System.currentTimeMillis()
            )
            d.upsert(completed)
            DiagnosticsLog.record("DOWNLOAD", "Completed ${service.name} (${published.sizeBytes / 1024} KB)")
        } catch (e: CancellationException) {
            if (pausedFlag || waitingWifiFlag) {
                runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_QUEUED, null) }
            }
            throw e
        } catch (e: Exception) {
            val msg = e.message?.take(120)?.ifBlank { null } ?: "Ошибка скачивания"
            DiagnosticsLog.record("DOWNLOAD", "Failed ${service.name}: $msg")
            runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_FAILED, msg) }
        } finally {
            tempFile?.let { runCatching { it.delete() } }
        }
    }

    private fun downloadDirectHttp(
        url: String,
        targetFile: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): String {
        var currentUrl = url
        for (hop in 0..4) {
            if (isCancelled()) throw CancellationException("Загрузка отменена")
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            var nextUrl: String? = null
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 25_000
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", VkHlsDownloader.USER_AGENT)
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("Пустой редирект ($code)")
                    nextUrl = URI(currentUrl).resolve(loc).toASCIIString()
                } else if (code in 200..299) {
                    val contentType = conn.contentType.orEmpty().lowercase()
                    val ext = when {
                        "flac" in contentType || currentUrl.contains(".flac", ignoreCase = true) -> "flac"
                        "aac" in contentType || "mp4" in contentType || currentUrl.contains(".m4a", ignoreCase = true) -> "m4a"
                        "ogg" in contentType -> "ogg"
                        else -> "mp3"
                    }
                    val total = conn.contentLengthLong
                    var received = 0L
                    conn.inputStream.use { input ->
                        BufferedOutputStream(FileOutputStream(targetFile), 32_768).use { out ->
                            val buf = ByteArray(16_384)
                            while (true) {
                                if (isCancelled()) throw CancellationException("Загрузка отменена")
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                received += n
                                if (total > 0L) onProgress(received.toFloat() / total.toFloat())
                            }
                        }
                    }
                    if (total > 0L && received < (total * 0.98).toLong()) {
                        throw IOException("Файл скачался не полностью")
                    }
                    if (received <= 0L) throw IOException("Сервер вернул пустой файл")
                    return ext
                } else {
                    throw IOException("Сервер ответил $code")
                }
            } finally {
                conn.disconnect()
            }
            currentUrl = nextUrl ?: throw IOException("Ошибка редиректа")
        }
        throw IOException("Слишком много редиректов")
    }

    private fun pruneMissingFilesInternal() {
        val ctx = appContext ?: return
        val d = dao ?: return
        val rows = runCatching { d.getAll() }.getOrDefault(emptyList())
        for (row in rows) {
            if (row.status == DOWNLOAD_STATUS_DONE && !DuetStorage.verifyAudioExists(ctx, row.fileUri)) {
                runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_FAILED, "Файл удалён с устройства") }
            }
        }
    }

    private fun ensureForegroundService() {
        val ctx = appContext ?: return
        runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
        }
    }
}
