package app.duet.mobile.local

import app.duet.mobile.appText
import app.duet.mobile.R

import android.content.Context
import app.duet.mobile.core.readBounded
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import app.duet.mobile.core.Track
import app.duet.mobile.database.LibraryDatabase
import app.duet.mobile.database.LocalAudioDao
import app.duet.mobile.database.LocalFolderRow
import app.duet.mobile.database.LocalTrackRow
import app.duet.mobile.diagnostics.DiagnosticsLog
import app.duet.mobile.settings.AppSettingsStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

internal data class LocalAudioSnapshot(
    val folders: List<LocalFolderRow> = emptyList(),
    val tracks: List<LocalTrackRow> = emptyList(),
    val scanning: Boolean = false
)

/**
 * Manages user-selected device folders via Android's Storage Access Framework (SAF).
 * Works identically on Android 8–16 without requesting broad storage permissions, supports
 * per-folder visibility modes (ALWAYS_IN_LIBRARY vs OFFLINE_ONLY), caches metadata by file
 * size+mtime, skips Duet's own `Music/Duet` folder, and reads embedded covers & sidecar `.lrc`.
 */
internal object LocalAudioManager {
    private const val MAX_SCAN_DEPTH = 8
    private const val MAX_TRACKS_PER_FOLDER = 8_000

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val trackById = ConcurrentHashMap<String, LocalTrackRow>()

    private val _state = MutableStateFlow(LocalAudioSnapshot())
    val state: StateFlow<LocalAudioSnapshot> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var dao: LocalAudioDao? = null
    @Volatile private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        AppSettingsStore.init(app)
        val db = LibraryDatabase.open(app)
        val localDao = db.localAudio()
        dao = localDao
        initialized = true

        scope.launch {
            combine(localDao.observeFolders(), localDao.observeTracks()) { folders, tracks ->
                folders to tracks
            }.collect { (folders, tracks) ->
                val liveIds = HashSet<String>(tracks.size)
                for (row in tracks) {
                    trackById[row.id] = row
                    liveIds.add(row.id)
                }
                trackById.keys.retainAll(liveIds)
                _state.value = _state.value.copy(folders = folders, tracks = tracks)
            }
        }
    }

    fun addFolder(treeUri: Uri, mode: LocalFolderMode, onResult: (String) -> Unit = {}) {
        val ctx = appContext ?: return
        val d = dao ?: return
        val uriString = treeUri.toString()
        if (isDuetDownloadsPath(uriString)) {
            onResult(appText(R.string.msg_music_duet_is_reserved_for_downloads))
            return
        }
        try {
            ctx.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
            onResult(appText(R.string.msg_couldn_t_save_folder_access_select))
            return
        }
        val name = extractDisplayFolderName(uriString)
        val now = System.currentTimeMillis()
        scope.launch {
            val found = runCatching {
                val row = LocalFolderRow(uriString, name, mode.name, now, 0L, 0)
                if (d.insertFolder(row) == -1L) d.updateFolderMode(uriString, mode.name)
                scanFolderInternal(uriString)
            }.getOrNull()
            withContext(Dispatchers.Main) {
                onResult(if (found == null) appText(R.string.msg_couldn_t_read_folder_try_scanning)
                    else appText(R.string.msg_added_tracks, name, found))
            }
        }
    }

    fun setFolderMode(treeUri: String, mode: LocalFolderMode) {
        val d = dao ?: return
        scope.launch {
            runCatching { d.updateFolderMode(treeUri, mode.name) }
        }
    }

    fun removeFolder(treeUri: String, onDone: (Boolean) -> Unit) {
        val ctx = appContext
        val d = dao
        scope.launch {
            val ok = runCatching { d?.deleteFolder(treeUri) == 1 }.getOrDefault(false)
            if (ok && ctx != null) {
                runCatching {
                    ctx.contentResolver.releasePersistableUriPermission(
                        treeUri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    fun rescanFolder(treeUri: String, onDone: (Int?) -> Unit = {}) {
        scope.launch {
            val count = scanFolderInternal(treeUri)
            withContext(Dispatchers.Main) { onDone(count) }
        }
    }

    fun rescanAll(onDone: (Int?) -> Unit = {}) {
        val d = dao ?: return
        scope.launch {
            val counts = runCatching { d.getFolders().map { scanFolderInternal(it.treeUri) } }.getOrNull()
            val total = counts?.takeIf { null !in it }?.filterNotNull()?.sum()
            withContext(Dispatchers.Main) { onDone(total) }
        }
    }

    fun tracksForMode(offlineActive: Boolean): List<Track> {
        val snap = _state.value
        return filterLocalTracksForMode(snap.tracks, snap.folders, offlineActive).map { it.toTrack() }
    }

    /** The index can be stale if a file was deleted outside Duet. IO thread only. */
    fun canOpen(trackId: String): Boolean {
        val uri = resolveLocalUriBlocking(trackId) ?: return false
        return try {
            appContext?.contentResolver?.openAssetFileDescriptor(uri.toUri(), "r")?.use { true } ?: false
        } catch (_: Exception) { false }
    }

    fun resolveLocalUriBlocking(trackId: String): String? {
        val row = trackById[trackId] ?: dao?.let { runCatching { it.findById(trackId) }.getOrNull() }
        return row?.fileUri?.takeIf { it.isNotBlank() }
    }

    fun readEmbeddedArtBytes(context: Context, fileUri: String): ByteArray? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context.applicationContext, fileUri.toUri())
            retriever.embeddedPicture
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()

    /** Look for a sidecar `.lrc` file with the same base name inside the track's folder. */
    fun readSidecarLrc(context: Context, trackId: String): String? {
        val row = trackById[trackId] ?: dao?.let { runCatching { it.findById(trackId) }.getOrNull() } ?: return null
        val targetName = row.fileName.substringBeforeLast('.') + ".lrc"
        return runCatching {
            val treeUri = row.folderUri.toUri()
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val audioId = DocumentsContract.getDocumentId(row.fileUri.toUri())
            val lrcUri = findFileByNameInTree(context, treeUri, rootDocId, audioId, targetName, depth = 0) ?: return null
            context.contentResolver.openInputStream(lrcUri)?.use { it.readBounded(1024 * 1024).toString(Charsets.UTF_8) }
        }.getOrNull()
    }

    private fun scanFolderInternal(folderUriStr: String): Int? {
        val ctx = appContext ?: return null
        val d = dao ?: return null
        _state.update { it.copy(scanning = true) }
        return try {
            val treeUri = folderUriStr.toUri()
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val existingByUri = d.getTracksInFolder(folderUriStr)
                .associateBy { it.fileUri }
            val minDurationMs = AppSettingsStore.state.value.minLocalDurationSec * 1000L
            val collected = ArrayList<LocalTrackRow>()

            walkTree(
                ctx = ctx,
                treeUri = treeUri,
                folderUriStr = folderUriStr,
                parentDocId = rootDocId,
                depth = 0,
                existingByUri = existingByUri,
                minDurationMs = minDurationMs,
                out = collected
            )

            d.replaceFolderTracks(folderUriStr, collected, System.currentTimeMillis())
            DiagnosticsLog.record("LOCAL", "Scanned folder: ${collected.size} tracks")
            collected.size
        } catch (e: Exception) {
            DiagnosticsLog.record("LOCAL", "Folder scan failed: ${e.javaClass.simpleName}")
            null
        } finally {
            _state.update { it.copy(scanning = false) }
        }
    }

    private fun walkTree(
        ctx: Context,
        treeUri: Uri,
        folderUriStr: String,
        parentDocId: String,
        depth: Int,
        existingByUri: Map<String, LocalTrackRow>,
        minDurationMs: Long,
        out: MutableList<LocalTrackRow>
    ) {
        check(depth <= MAX_SCAN_DEPTH) { "Folder depth limit" }
        if (isDuetDownloadsPath(parentDocId)) return

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        // An unavailable or still-loading provider is not an empty folder.
        val result = checkNotNull(ctx.contentResolver.query(childrenUri, projection, null, null, null))
        result.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            check(nameIdx >= 0 && mimeIdx >= 0)
            while (cursor.moveToNext()) {
                val docId = checkNotNull(cursor.getString(idIdx))
                val displayName = checkNotNull(cursor.getString(nameIdx))
                val mime = checkNotNull(cursor.getString(mimeIdx))
                val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                val lastMod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (!displayName.startsWith(".") && !isDuetDownloadsPath(docId)) {
                        walkTree(ctx, treeUri, folderUriStr, docId, depth + 1, existingByUri, minDurationMs, out)
                    }
                    continue
                }

                if (!isAudioFileName(displayName) && !mime.startsWith("audio/")) continue
                check(out.size < MAX_TRACKS_PER_FOLDER) { "Track limit" }
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                val uriStr = docUri.toString()

                val cached = existingByUri[uriStr]
                if (cached != null && cached.sizeBytes == size && cached.lastModifiedMs == lastMod) {
                    if (minDurationMs <= 0L || cached.durationMs == 0L || cached.durationMs >= minDurationMs) {
                        out.add(cached)
                    }
                    continue
                }

                val extracted = extractTrackMetadata(
                    ctx = ctx,
                    docUri = docUri,
                    uriStr = uriStr,
                    folderUriStr = folderUriStr,
                    fileName = displayName,
                    sizeBytes = size,
                    lastModifiedMs = lastMod
                )
                if (minDurationMs <= 0L || extracted.durationMs == 0L || extracted.durationMs >= minDurationMs) {
                    out.add(extracted)
                }
            }
            val extras = cursor.extras
            check(!extras.getBoolean(DocumentsContract.EXTRA_LOADING) &&
                !extras.containsKey(DocumentsContract.EXTRA_ERROR))
        }
    }

    private fun extractTrackMetadata(
        ctx: Context,
        docUri: Uri,
        uriStr: String,
        folderUriStr: String,
        fileName: String,
        sizeBytes: Long,
        lastModifiedMs: Long
    ): LocalTrackRow {
        var tagTitle: String? = null
        var tagArtist: String? = null
        var tagAlbum: String? = null
        var durationMs = 0L
        var hasArt = false

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(ctx, docUri)
            tagTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.let(::repairCyrillicMojibake)?.takeIf { it.isNotBlank() }
            tagArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.let(::repairCyrillicMojibake)?.takeIf { it.isNotBlank() }
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?.let(::repairCyrillicMojibake)?.takeIf { it.isNotBlank() }
            tagAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.let(::repairCyrillicMojibake)?.takeIf { it.isNotBlank() }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            hasArt = retriever.embeddedPicture?.isNotEmpty() == true
        } catch (_: Exception) {
            // Fall back to filename metadata cleanly.
        } finally {
            runCatching { retriever.release() }
        }

        val (fallbackArtist, fallbackTitle) = parseFilenameMetadata(fileName)
        return LocalTrackRow(
            id = localTrackIdForUri(uriStr),
            folderUri = folderUriStr,
            fileUri = uriStr,
            fileName = fileName,
            title = tagTitle ?: fallbackTitle,
            artist = tagArtist ?: fallbackArtist,
            album = tagAlbum,
            durationMs = durationMs,
            sizeBytes = sizeBytes,
            lastModifiedMs = lastModifiedMs,
            hasEmbeddedArt = hasArt
        )
    }

    private fun findFileByNameInTree(
        ctx: Context,
        treeUri: Uri,
        parentDocId: String,
        audioId: String,
        targetFileName: String,
        depth: Int
    ): Uri? {
        if (depth > MAX_SCAN_DEPTH) return null
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val directories = mutableListOf<String>()
        var containsAudio = false
        var sidecar: Uri? = null
        ctx.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null).orEmpty()
                val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null).orEmpty()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    directories += docId
                } else if (docId == audioId) {
                    containsAudio = true
                } else if (name.equals(targetFileName, ignoreCase = true)) {
                    sidecar = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                }
            }
        }
        if (containsAudio) return sidecar
        for (dir in directories) {
            findFileByNameInTree(ctx, treeUri, dir, audioId, targetFileName, depth + 1)?.let { return it }
        }
        return null
    }
}
