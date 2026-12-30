package app.duet.mobile.downloads

import app.duet.mobile.appText
import app.duet.mobile.R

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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal const val DOWNLOAD_STATUS_QUEUED = "QUEUED"
internal const val DOWNLOAD_STATUS_DOWNLOADING = "DOWNLOADING"
internal const val DOWNLOAD_STATUS_DONE = "DONE"
internal const val DOWNLOAD_STATUS_FAILED = "FAILED"

// Persist a reason, not the current UI language. Recognize descriptions written
// by previous versions without changing existing rows or external messages.
internal fun downloadFailureText(reason: String?): String = when (reason) {
    "CLOSED", "Прервано при закрытии" -> appText(R.string.msg_interrupted_when_the_app_closed)
    "MISSING", "Файл удалён с устройства" -> appText(R.string.msg_file_removed_from_device)
    "UNKNOWN_SERVICE", "Неизвестный сервис" -> appText(R.string.msg_unknown_service)
    "INTERRUPTED", "Загрузка прервана" -> appText(R.string.msg_download_interrupted)
    "DOWNLOAD_FAILED", "Ошибка скачивания" -> appText(R.string.msg_download_failed_622)
    "DELETE_FAILED", "Не удалось удалить файл. Повторите удаление." ->
        appText(R.string.msg_couldn_t_delete_the_file_try)
    else -> reason ?: appText(R.string.msg_download_failed)
}

internal class DownloadIndex(val items: List<DownloadedTrackRow> = emptyList()) {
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
}

internal data class DownloadsSnapshot(
    val index: DownloadIndex = DownloadIndex(),
    val progressByTrackKey: Map<String, Float> = emptyMap(),
    val paused: Boolean = false,
    val waitingForWifi: Boolean = false,
    val workers: Int = 0,
    val pauseReason: String? = null,
    val starting: Boolean = false
) {
    val items get() = index.items
    val doneItems get() = index.doneItems
    val activeItems get() = index.activeItems
    val failedItems get() = index.failedItems
    val doneTrackKeys get() = index.doneTrackKeys
    val doneMediaKeys get() = index.doneMediaKeys
    val byTrackKey get() = index.byTrackKey
    val totalBytes get() = index.totalBytes
    val doneCount get() = index.doneCount
    val activeCount get() = index.activeCount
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
    private val _indexReady = MutableStateFlow(false)
    val indexReady = _indexReady.asStateFlow()

    // One coordinator owns job lifetimes and all user commands. Workers never wait for it.
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private fun command(block: suspend () -> Unit) {
        commands.trySend(block).getOrThrow()
    }
    private val progressMap = ConcurrentHashMap<String, Float>()
    private val completedByMedia = ConcurrentHashMap<String, DownloadedTrackRow>()
    private val completedByTrack = ConcurrentHashMap<String, DownloadedTrackRow>()

    private val _state = MutableStateFlow(DownloadsSnapshot())
    val state: StateFlow<DownloadsSnapshot> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var dao: DownloadDao? = null
    @Volatile private var pausedFlag = false
    @Volatile private var pauseReason: String? = null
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
            for (action in commands) {
                try {
                    action()
                    publish()
                    maybePump()
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    DiagnosticsLog.record("DOWNLOAD", "Queue error: ${e.javaClass.simpleName}")
                }
            }
        }
        command { downloadDao.markInterruptedAsFailed() }
        scope.launch {
            downloadDao.observeAll().collect { rows ->
                syncFastLookup(rows)
                publish(DownloadIndex(rows))
                if (!_indexReady.value) {
                    _indexReady.value = true
                    command { verifyFilesAsync() }
                }
            }
        }
        scope.launch {
            combine(NetworkMonitor.status, AppSettingsStore.state, AppSettingsStore.loaded) { net, settings, loaded ->
                loaded && !settings.offlineMode && (!settings.downloadWifiOnly || net.isWifi)
            }.distinctUntilChanged().collect { allowed ->
                command {
                    waitingWifiFlag = !allowed
                    if (!allowed) stopJobs()
                }
            }
        }
    }

    fun enqueue(tracks: List<Track>, onDone: (Int?) -> Unit) = command {
        val added = runCatching { enqueueNow(tracks) }.getOrNull()
        withContext(Dispatchers.Main) { onDone(added) }
    }

    private fun enqueueNow(tracks: List<Track>): Int {
        val d = checkNotNull(dao)
        val candidates = tracks.filter { it.source.isOnlineService && it.available }.distinctBy { it.key }
        if (candidates.isEmpty()) return 0
        var addedCount = 0
        val now = System.currentTimeMillis()
        val toInsert = ArrayList<DownloadedTrackRow>()
        val existing = d.getAll().associateBy { it.trackKey }

        for (track in candidates) {
            val cur = existing[track.key]
            if (cur != null && (cur.status == DOWNLOAD_STATUS_DONE ||
                    cur.status == DOWNLOAD_STATUS_DOWNLOADING ||
                    cur.status == DOWNLOAD_STATUS_QUEUED || !mayRetry(cur))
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
            d.upsertAll(toInsert)
            pausedFlag = false
        }
        return addedCount
    }

    fun pauseAll() = pauseWithReason(null)

    fun pauseWithReason(reason: String?) = command {
        pauseReason = reason
        pausedFlag = true
        publish()
        stopJobs()
    }

    fun resumeAll() = command { pausedFlag = false }

    private fun mayRetry(row: DownloadedTrackRow): Boolean =
        row.fileUri.isBlank() || DuetStorage.audioExists(checkNotNull(appContext), row.fileUri) == false

    fun retry(trackKey: String) = command {
        val d = checkNotNull(dao)
        val row = d.findByTrackKey(trackKey) ?: return@command
        if (row.status == DOWNLOAD_STATUS_FAILED && mayRetry(row)) {
            d.retryMissing(trackKey)
            pausedFlag = false
        }
    }

    fun retryAllFailed() = command {
        val d = checkNotNull(dao)
        for (row in d.getAll().filter { it.status == DOWNLOAD_STATUS_FAILED && mayRetry(it) }) {
            d.retryMissing(row.trackKey)
        }
        pausedFlag = false
    }

    fun cancelPendingAndFailed(onDone: (Boolean) -> Unit = {}) = command {
        val ok = runCatching {
            stopJobs()
            checkNotNull(dao).deletePendingAndFailed()
        }.isSuccess
        pausedFlag = !ok
        withContext(Dispatchers.Main) { onDone(ok) }
    }

    fun remove(trackKey: String, confirmedUri: String?, onDone: (Boolean) -> Unit) =
        removeMatching(trackKey, confirmedUri, onDone)
    fun removeAll(onDone: (Boolean) -> Unit = {}) = removeMatching(null, null, onDone)

    private fun removeMatching(key: String?, confirmedUri: String?, onDone: (Boolean) -> Unit) = command {
        val ok = runCatching {
            stopJobs(key)
            val d = checkNotNull(dao)
            val ctx = checkNotNull(appContext)
            val rows = if (key == null) d.getAll() else listOfNotNull(d.findByTrackKey(key))
            // The transfer may have completed while a cancel tap waited in the command queue.
            if (key != null && rows.singleOrNull()?.let { !allowsRemoval(it.status, it.fileUri, confirmedUri) } != false) {
                withContext(Dispatchers.Main) { onDone(false) }
                return@command
            }
            var success = true
            for (row in rows) {
                if (DuetStorage.deleteAudioFile(ctx, row.fileUri) &&
                    DuetStorage.deleteLocalAuxFile(row.coverLocalPath) &&
                    DuetStorage.deleteLocalAuxFile(row.lyricsPath)
                ) {
                    d.deleteByTrackKey(row.trackKey)
                } else success = false
            }
            success
        }.getOrDefault(false)
        if (!ok) pausedFlag = true
        withContext(Dispatchers.Main) { onDone(ok) }
    }

    @Synchronized
    fun verifyFilesAsync() {
        if (verification?.isActive == true) return
        verification = scope.launch { pruneMissingFilesInternal() }
    }

    private var verification: Job? = null

    /** Fast lookup used by Media3 resolver on IO thread before touching network. */
    fun resolveOfflineUriBlocking(mediaKey: String): String? {
        val ctx = appContext ?: return null
        val row = completedByMedia[mediaKey]
            ?: dao?.let { runCatching { it.findDoneByMediaKey(mediaKey) }.getOrNull() }
            ?: return null
        if (row.fileUri.isBlank()) return null
        when (DuetStorage.audioExists(ctx, row.fileUri)) {
            true -> return row.fileUri
            null -> return null
            false -> Unit
        }
        // File was deleted externally from Music/Duet — mark as missing so playback can fall back cleanly.
        command { dao?.markMissing(row.trackKey, row.fileUri) }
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

    @Synchronized
    private fun publish(index: DownloadIndex? = null) {
        _state.value = DownloadsSnapshot(index ?: _state.value.index, HashMap(progressMap), pausedFlag, waitingWifiFlag, activeJobs.size, if (pausedFlag) pauseReason else null, starting)
    }

    private suspend fun stopJobs(key: String? = null) {
        val stopping = activeJobs.filterKeys { key == null || key == it }
        stopping.values.forEach { it.cancel() }
        stopping.values.joinAll()
        for (k in stopping.keys) {
            activeJobs.remove(k)
            progressMap.remove(k)
            dao?.requeueInterrupted(k)
        }
    }

    @Volatile private var starting = false

    private fun maybePump() {
        val d = dao ?: return
        if (pausedFlag || !_indexReady.value || !AppSettingsStore.loaded.value || waitingWifiFlag) return
        if (AppSettingsStore.state.value.offlineMode) return
        if (AppSettingsStore.state.value.downloadWifiOnly && !NetworkMonitor.status.value.isWifi) return
        val slots = MAX_CONCURRENCY - activeJobs.size
        if (slots <= 0) return
        val queued = d.nextQueued(slots)
        if (queued.isEmpty()) return
        pauseReason = null
        starting = true
        publish()
        try {
            if (activeJobs.isEmpty() && !ensureForegroundService()) {
                pausedFlag = true
                pauseReason = appText(R.string.msg_android_blocked_background_downloads_open_duet)
                return
            }
            for (row in queued) {
                if (activeJobs.containsKey(row.trackKey)) continue
                d.updateStatus(row.trackKey, DOWNLOAD_STATUS_DOWNLOADING, null)
                val job = scope.launch(start = CoroutineStart.LAZY) { runOne(row, d) }
                activeJobs[row.trackKey] = job
                job.invokeOnCompletion {
                    command {
                        if (activeJobs[row.trackKey] === job) {
                            activeJobs.remove(row.trackKey)
                            progressMap.remove(row.trackKey)
                        }
                    }
                }
                job.start()
            }
        } finally {
            starting = false
            publish()
        }
    }

    private suspend fun runOne(row: DownloadedTrackRow, d: DownloadDao) {
        val ctx = appContext ?: return
        val service = runCatching { Source.valueOf(row.service) }.getOrNull() ?: run {
            runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_FAILED, "UNKNOWN_SERVICE") }
            return
        }
        val worker = currentCoroutineContext()
        var tempFile: File? = null
        var publishedUri: String? = null
        var savedCover: String? = null
        var savedLyrics: String? = null
        try {
            if (!DuetStorage.hasEnoughStorage(ctx)) {
                throw IOException(appText(R.string.msg_not_enough_space_under_150_mb))
            }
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
                        isCancelled = { !worker.isActive },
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
                    isCancelled = { !worker.isActive },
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

            worker.ensureActive()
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

            publishedUri = published.fileUri
            worker.ensureActive()
            // Save offline cover & lyrics so airplane mode keeps artwork and synced karaoke lyrics.
            val localCover = DuetStorage.saveOfflineCover(ctx, row.trackKey, row.coverUrl)
            savedCover = localCover
            worker.ensureActive()
            val trackObj = runCatching {
                Track(service, row.trackId, row.title, row.artist, row.durationMs, row.albumId, true, row.coverUrl)
            }.getOrNull()
            val localLyrics = trackObj?.let { t ->
                runCatching { LyricsRepository.default.load(t) }.getOrNull()
                    ?.let { DuetStorage.saveOfflineLyrics(ctx, row.trackKey, it) }
            }

            savedLyrics = localLyrics
            worker.ensureActive()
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
            publishedUri = null
            DiagnosticsLog.record("DOWNLOAD", "Completed ${service.name} (${published.sizeBytes / 1024} KB)")
        } catch (e: CancellationException) {
            if (worker.isActive) runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_FAILED, "INTERRUPTED") }
            throw e
        } catch (e: Exception) {
            worker.ensureActive()
            val msg = "DOWNLOAD_FAILED"
            DiagnosticsLog.record("DOWNLOAD", "Failed ${service.name}: $msg")
            runCatching { d.updateStatus(row.trackKey, DOWNLOAD_STATUS_FAILED, msg) }
        } finally {
            publishedUri?.let { uri ->
                if (!DuetStorage.deleteAudioFile(ctx, uri)) {
                    // Keep the location so removal can be retried if the provider refuses cleanup.
                    runCatching { d.upsert(row.copy(fileUri = uri, status = DOWNLOAD_STATUS_FAILED,
                        error = "DELETE_FAILED")) }
                }
                DuetStorage.deleteLocalAuxFile(savedCover)
                DuetStorage.deleteLocalAuxFile(savedLyrics)
            }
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
            if (isCancelled()) throw CancellationException(appText(R.string.msg_download_canceled))
            if (!currentUrl.startsWith("https://", true)) throw IOException(appText(R.string.msg_https_required))
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            var nextUrl: String? = null
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 25_000
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept-Encoding", "identity")
                conn.setRequestProperty("User-Agent", VkHlsDownloader.USER_AGENT)
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException(appText(R.string.msg_empty_redirect, code))
                    nextUrl = URI(currentUrl).resolve(loc).toASCIIString()
                } else if (code == 200 && conn.getHeaderField("Content-Range") == null) {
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
                                if (isCancelled()) throw CancellationException(appText(R.string.msg_download_canceled))
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                received += n
                                if (total > 0L) onProgress(received.toFloat() / total.toFloat())
                            }
                        }
                    }
                    app.duet.mobile.core.requireCompleteBody(total, received)
                    return ext
                } else {
                    throw IOException(appText(R.string.msg_server_response, code))
                }
            } finally {
                conn.disconnect()
            }
            currentUrl = nextUrl ?: throw IOException(appText(R.string.msg_redirect_failed))
        }
        throw IOException(appText(R.string.msg_too_many_redirects))
    }

    private fun pruneMissingFilesInternal() {
        val ctx = appContext ?: return
        val d = dao ?: return
        val rows = runCatching { d.getAll() }.getOrDefault(emptyList())
        for (row in rows) {
            if (row.status == DOWNLOAD_STATUS_DONE && DuetStorage.audioExists(ctx, row.fileUri) == false) {
                runCatching { d.markMissing(row.trackKey, row.fileUri) }
            }
        }
    }

    private fun ensureForegroundService(): Boolean {
        val ctx = appContext ?: return false
        return runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
            true
        }.getOrDefault(false)
    }
}

internal fun allowsRemoval(status: String, uri: String, confirmedUri: String?): Boolean =
    if (status == DOWNLOAD_STATUS_DONE || uri.isNotBlank()) confirmedUri == uri else confirmedUri == null
