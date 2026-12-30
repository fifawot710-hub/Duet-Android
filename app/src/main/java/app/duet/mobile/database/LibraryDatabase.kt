package app.duet.mobile.database

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.duet.mobile.core.Track
import app.duet.mobile.queue.itemService
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "libraries", primaryKeys = ["service", "owner"])
internal data class LibraryRow(
    val service: String, val owner: String, val updatedAtMs: Long, val trackCount: Int
)

@Entity(
    tableName = "liked_tracks",
    primaryKeys = ["service", "owner", "trackId"],
    indices = [Index(value = ["service", "owner", "position"], unique = true)],
    foreignKeys = [ForeignKey(
        entity = LibraryRow::class,
        parentColumns = ["service", "owner"], childColumns = ["service", "owner"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class LikedRow(
    val service: String, val owner: String, val trackId: String, val position: Int,
    val title: String, val artist: String, val durationMs: Long, val albumId: String?,
    @ColumnInfo(defaultValue = "1") val available: Boolean = true,
    val coverUrl: String? = null
)

@Entity(tableName = "queue_state")
internal data class QueueStateRow(
    @PrimaryKey val id: Int = 0,
    val currentIndex: Int,
    val positionMs: Long,
    val yandexOwner: String?,
    val vkOwner: String?,
    val itemCount: Int,
    val updatedAtMs: Long,
    @ColumnInfo(defaultValue = "0") val repeatMode: Int = 0,
    @ColumnInfo(defaultValue = "0") val shuffleEnabled: Boolean = false
)

@Entity(
    tableName = "queue_items",
    indices = [Index(value = ["queueId", "position"], unique = true)],
    foreignKeys = [ForeignKey(
        entity = QueueStateRow::class,
        parentColumns = ["id"], childColumns = ["queueId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class QueueItemRow(
    @PrimaryKey val position: Int,
    val queueId: Int = 0,
    val mediaKey: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val coverUrl: String? = null,
    val occurrence: Long? = null
)

@Entity(
    tableName = "queue_original_items",
    indices = [Index(value = ["queueId", "position"], unique = true)],
    foreignKeys = [ForeignKey(
        entity = QueueStateRow::class,
        parentColumns = ["id"], childColumns = ["queueId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class QueueOriginalItemRow(
    @PrimaryKey val position: Int,
    val queueId: Int = 0,
    val mediaKey: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val coverUrl: String? = null,
    val occurrence: Long? = null
)

@Entity(
    tableName = "play_history",
    indices = [Index(value = ["playedAtMs"])]
)
internal data class PlayHistoryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val mediaKey: String,
    val service: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val listenedMs: Long,
    val coverUrl: String? = null,
    val playedAtMs: Long,
    val origin: String = "LIBRARY",
    val rescuedFrom: String? = null
)

@Entity(
    tableName = "downloaded_tracks",
    indices = [
        Index(value = ["mediaKey"]),
        Index(value = ["status"])
    ]
)
internal data class DownloadedTrackRow(
    @PrimaryKey val trackKey: String,
    val mediaKey: String,
    val service: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val albumId: String? = null,
    val coverUrl: String? = null,
    val coverLocalPath: String? = null,
    val lyricsPath: String? = null,
    val fileUri: String = "",
    val relativePath: String = "",
    val sizeBytes: Long = 0L,
    val status: String = "QUEUED",
    val error: String? = null,
    val addedAtMs: Long = 0L,
    val completedAtMs: Long = 0L
)

@Entity(tableName = "local_folders")
internal data class LocalFolderRow(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val mode: String = "ALWAYS_IN_LIBRARY",
    val addedAtMs: Long = 0L,
    val lastScannedMs: Long = 0L,
    val trackCount: Int = 0
)

@Entity(
    tableName = "local_tracks",
    indices = [
        Index(value = ["folderUri"]),
        Index(value = ["fileUri"], unique = true)
    ],
    foreignKeys = [ForeignKey(
        entity = LocalFolderRow::class,
        parentColumns = ["treeUri"], childColumns = ["folderUri"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class LocalTrackRow(
    @PrimaryKey val id: String,
    val folderUri: String,
    val fileUri: String,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val hasEmbeddedArt: Boolean = false
)

@Entity(tableName = "duet_playlists")
internal data class DuetPlaylistRow(
    @PrimaryKey val id: String,
    val title: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "duet_playlist_tracks",
    primaryKeys = ["playlistId", "trackKey"],
    indices = [Index(value = ["playlistId", "position"])],
    foreignKeys = [ForeignKey(
        entity = DuetPlaylistRow::class,
        parentColumns = ["id"], childColumns = ["playlistId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class DuetPlaylistTrackRow(
    val playlistId: String,
    val trackKey: String,
    val position: Int,
    val service: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val albumId: String? = null,
    val coverUrl: String? = null,
    val localUri: String? = null
)

@Dao
internal abstract class LibraryDao : LibraryStore {
    @Query("SELECT * FROM libraries WHERE service = :service AND owner = :owner")
    protected abstract fun header(service: String, owner: String): LibraryRow?

    @Query("SELECT * FROM liked_tracks WHERE service = :service AND owner = :owner ORDER BY position")
    protected abstract fun ordered(service: String, owner: String): List<LikedRow>

    @Query("DELETE FROM libraries WHERE service = :service AND owner = :owner")
    protected abstract fun remove(service: String, owner: String)

    @Insert protected abstract fun insertLibrary(header: LibraryRow)
    @Insert protected abstract fun insertTracks(rows: List<LikedRow>)

    @Transaction
    override fun read(owner: LibraryOwner): List<Track>? {
        val service = owner.service.name
        val header = header(service, owner.key) ?: return null
        val rows = ordered(service, owner.key)
        check(rows.size == header.trackCount)
        return rows.mapIndexed { i, row ->
            check(i == row.position)
            Track(owner.service, row.trackId, row.title, row.artist, row.durationMs, row.albumId, row.available, row.coverUrl)
        }
    }

    /** Parent deletion, cascaded children and all inserts commit or roll back together. */
    @Transaction
    override fun replace(owner: LibraryOwner, tracks: List<Track>) {
        val service = owner.service.name
        val rows = tracks.mapIndexed { i, t ->
            require(t.source == owner.service)
            LikedRow(service, owner.key, t.id, i, t.title, t.artist, t.duration, t.albumId, t.available, t.coverUrl)
        }
        remove(service, owner.key)
        insertLibrary(LibraryRow(service, owner.key, System.currentTimeMillis(), rows.size))
        insertTracks(rows)
    }
}

@Dao
internal abstract class QueueDao : QueueStore {
    @Query("SELECT * FROM queue_state WHERE id = 0")
    protected abstract fun state(): QueueStateRow?

    @Query("SELECT * FROM queue_items WHERE queueId = 0 ORDER BY position")
    protected abstract fun items(): List<QueueItemRow>

    @Query("SELECT * FROM queue_original_items WHERE queueId = 0 ORDER BY position")
    protected abstract fun originalItems(): List<QueueOriginalItemRow>

    @Query("DELETE FROM queue_state WHERE id = 0")
    protected abstract fun deleteState()

    @Insert protected abstract fun insertState(state: QueueStateRow)
    @Insert protected abstract fun insertItems(rows: List<QueueItemRow>)
    @Insert protected abstract fun insertOriginalItems(rows: List<QueueOriginalItemRow>)

    @Query("UPDATE queue_state SET currentIndex = :currentIndex, positionMs = :positionMs, updatedAtMs = :updatedAtMs WHERE id = 0")
    protected abstract fun updateStatePosition(currentIndex: Int, positionMs: Long, updatedAtMs: Long): Int

    @Query("UPDATE queue_state SET repeatMode = :repeatMode, shuffleEnabled = :shuffleEnabled, updatedAtMs = :updatedAtMs WHERE id = 0")
    protected abstract fun updateStateModes(repeatMode: Int, shuffleEnabled: Boolean, updatedAtMs: Long): Int

    @Transaction
    override fun read(): QueueSnapshot? {
        val header = state() ?: return null
        val rows = items()
        if (rows.isEmpty() || rows.size != header.itemCount) return null
        val restored = ArrayList<PersistedQueueItem>(rows.size)
        for (i in rows.indices) {
            val row = rows[i]
            if (row.position != i || itemService(row.mediaKey) == null) return null
            restored.add(PersistedQueueItem(row.mediaKey, row.title, row.artist, row.durationMs.coerceAtLeast(0L), row.coverUrl, row.occurrence))
        }
        val rawOriginal = originalItems()
        val original = if (header.shuffleEnabled && rawOriginal.isNotEmpty()) {
            val out = ArrayList<PersistedQueueItem>(rawOriginal.size)
            for (i in rawOriginal.indices) {
                val row = rawOriginal[i]
                if (row.position != i || itemService(row.mediaKey) == null) break
                out.add(PersistedQueueItem(row.mediaKey, row.title, row.artist, row.durationMs.coerceAtLeast(0L), row.coverUrl, row.occurrence))
            }
            if (out.size == rawOriginal.size) out else emptyList()
        } else emptyList()

        // Old snapshots have no occurrence IDs. Pair by ordinal once: the exact
        // shuffle permutation of identical entries was never saved before v7.
        val legacy = mutableMapOf<String, ArrayDeque<Long>>()
        val baseline = original.mapIndexed { i, item ->
            if (item.occurrence != null) item else {
                val id = -1L - i
                legacy.getOrPut(item.key) { ArrayDeque() }.addLast(id)
                item.copy(occurrence = id)
            }
        }
        return QueueSnapshot(
            items = restored.mapIndexed { i, item ->
                if (item.occurrence != null) item
                else item.copy(occurrence = legacy[item.key]?.removeFirstOrNull() ?: (-1L - original.size - i))
            },
            currentIndex = header.currentIndex.coerceIn(0, restored.lastIndex),
            positionMs = header.positionMs.coerceAtLeast(0L),
            yandexOwner = header.yandexOwner?.takeIf { it.isNotBlank() },
            vkOwner = header.vkOwner?.takeIf { it.isNotBlank() },
            updatedAtMs = header.updatedAtMs,
            repeatMode = header.repeatMode,
            shuffleEnabled = header.shuffleEnabled && original.isNotEmpty(),
            originalItems = baseline
        )
    }

    /** Parent deletion cascades queue_items & queue_original_items; full queue replacement commits atomically. */
    @Transaction
    override fun replace(snapshot: QueueSnapshot) {
        val rows = snapshot.items.mapIndexed { i, item ->
            QueueItemRow(
                position = i,
                queueId = 0,
                mediaKey = item.key,
                title = item.title,
                artist = item.artist,
                durationMs = item.durationMs.coerceAtLeast(0L),
                coverUrl = item.coverUrl,
                occurrence = item.occurrence
            )
        }
        val origRows = if (snapshot.shuffleEnabled) {
            snapshot.originalItems.mapIndexed { i, item ->
                QueueOriginalItemRow(
                    position = i,
                    queueId = 0,
                    mediaKey = item.key,
                    title = item.title,
                    artist = item.artist,
                    durationMs = item.durationMs.coerceAtLeast(0L),
                    coverUrl = item.coverUrl,
                    occurrence = item.occurrence
                )
            }
        } else emptyList()

        deleteState()
        insertState(
            QueueStateRow(
                id = 0,
                currentIndex = snapshot.currentIndex,
                positionMs = snapshot.positionMs,
                yandexOwner = snapshot.yandexOwner,
                vkOwner = snapshot.vkOwner,
                itemCount = rows.size,
                updatedAtMs = snapshot.updatedAtMs,
                repeatMode = snapshot.repeatMode,
                shuffleEnabled = snapshot.shuffleEnabled
            )
        )
        insertItems(rows)
        if (origRows.isNotEmpty()) insertOriginalItems(origRows)
    }

    override fun updatePosition(currentIndex: Int, positionMs: Long, updatedAtMs: Long) {
        check(updateStatePosition(currentIndex.coerceAtLeast(0), positionMs.coerceAtLeast(0L), updatedAtMs) == 1)
    }

    @Transaction
    override fun updatePlayback(snapshot: QueueSnapshot) {
        updateModes(snapshot.repeatMode, snapshot.shuffleEnabled, snapshot.updatedAtMs)
        updatePosition(snapshot.currentIndex, snapshot.positionMs, snapshot.updatedAtMs)
    }

    override fun updateModes(repeatMode: Int, shuffleEnabled: Boolean, updatedAtMs: Long) {
        check(updateStateModes(repeatMode, shuffleEnabled, updatedAtMs) == 1)
    }

    override fun clear() {
        deleteState()
    }
}

@Dao
internal abstract class HistoryDao {
    @Insert
    abstract fun insert(row: PlayHistoryRow): Long

    @Query("SELECT * FROM play_history ORDER BY playedAtMs DESC LIMIT :limit")
    abstract fun observeRecent(limit: Int = 250): Flow<List<PlayHistoryRow>>

    @Query("SELECT * FROM play_history ORDER BY playedAtMs DESC LIMIT 5000")
    abstract fun observeAll(): Flow<List<PlayHistoryRow>>

    @Query("SELECT COUNT(*) FROM play_history")
    abstract fun observeCount(): Flow<Int>

    @Query("UPDATE play_history SET listenedMs = :ms WHERE id = :id AND listenedMs < :ms")
    abstract fun extendPlay(id: Long, ms: Long)

    @Query("DELETE FROM play_history")
    abstract fun clearAll()

    @Query(
        "DELETE FROM play_history WHERE id NOT IN " +
            "(SELECT id FROM play_history ORDER BY playedAtMs DESC LIMIT :keepLimit)"
    )
    abstract fun trimOld(keepLimit: Int = 5000)

    @Transaction
    open fun recordAndTrim(row: PlayHistoryRow, keepLimit: Int = 5000) {
        insert(row)
        trimOld(keepLimit)
    }
}

@Dao
internal abstract class DownloadDao {
    @Query("SELECT * FROM downloaded_tracks ORDER BY addedAtMs DESC")
    abstract fun observeAll(): Flow<List<DownloadedTrackRow>>

    @Query("SELECT * FROM downloaded_tracks ORDER BY addedAtMs DESC")
    abstract fun getAll(): List<DownloadedTrackRow>

    @Query("SELECT * FROM downloaded_tracks WHERE trackKey = :trackKey LIMIT 1")
    abstract fun findByTrackKey(trackKey: String): DownloadedTrackRow?

    @Query("SELECT * FROM downloaded_tracks WHERE mediaKey = :mediaKey AND status = 'DONE' LIMIT 1")
    abstract fun findDoneByMediaKey(mediaKey: String): DownloadedTrackRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun upsert(row: DownloadedTrackRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun upsertAll(rows: List<DownloadedTrackRow>)

    @Query("UPDATE downloaded_tracks SET status = :status, error = :error WHERE trackKey = :trackKey")
    abstract fun updateStatus(trackKey: String, status: String, error: String?)

    @Query("UPDATE downloaded_tracks SET coverLocalPath = :coverLocalPath WHERE trackKey = :trackKey")
    abstract fun updateCoverLocalPath(trackKey: String, coverLocalPath: String?)

    @Query("UPDATE downloaded_tracks SET lyricsPath = :lyricsPath WHERE trackKey = :trackKey")
    abstract fun updateLyricsPath(trackKey: String, lyricsPath: String?)

    @Query("UPDATE downloaded_tracks SET status = 'FAILED', error = 'CLOSED' WHERE status = 'DOWNLOADING'")
    abstract fun markInterruptedAsFailed()

    @Query("DELETE FROM downloaded_tracks WHERE trackKey = :trackKey")
    abstract fun deleteByTrackKey(trackKey: String)

    @Query("SELECT * FROM downloaded_tracks WHERE status = 'QUEUED' ORDER BY addedAtMs, rowid LIMIT :limit")
    abstract fun nextQueued(limit: Int): List<DownloadedTrackRow>

    @Query("UPDATE downloaded_tracks SET status = 'QUEUED', error = NULL WHERE trackKey = :key AND status = 'DOWNLOADING'")
    abstract fun requeueInterrupted(key: String)

    @Query("UPDATE downloaded_tracks SET status = 'QUEUED', error = NULL, fileUri = '' WHERE trackKey = :key AND status = 'FAILED'")
    abstract fun retryMissing(key: String)

    @Query("UPDATE downloaded_tracks SET status = 'FAILED', error = 'MISSING' " +
        "WHERE trackKey = :key AND fileUri = :uri AND status = 'DONE'")
    abstract fun markMissing(key: String, uri: String)

    @Query("DELETE FROM downloaded_tracks WHERE status != 'DONE' AND fileUri = ''")
    abstract fun deletePendingAndFailed()

    @Query("DELETE FROM downloaded_tracks")
    abstract fun deleteAll()
}

@Dao
internal abstract class LocalAudioDao {
    @Query("SELECT * FROM local_folders ORDER BY addedAtMs DESC")
    abstract fun observeFolders(): Flow<List<LocalFolderRow>>

    @Query("SELECT * FROM local_folders ORDER BY addedAtMs DESC")
    abstract fun getFolders(): List<LocalFolderRow>

    // REPLACE deletes the parent and cascades to its previous index.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insertFolder(folder: LocalFolderRow): Long

    @Query("UPDATE local_folders SET mode = :mode WHERE treeUri = :treeUri")
    abstract fun updateFolderMode(treeUri: String, mode: String)

    @Query("UPDATE local_folders SET lastScannedMs = :lastScannedMs, trackCount = :trackCount WHERE treeUri = :treeUri")
    abstract fun updateFolderScanStats(treeUri: String, lastScannedMs: Long, trackCount: Int)

    @Query("DELETE FROM local_folders WHERE treeUri = :treeUri")
    abstract fun deleteFolder(treeUri: String): Int

    @Query("SELECT * FROM local_tracks ORDER BY artist COLLATE NOCASE ASC, title COLLATE NOCASE ASC")
    abstract fun observeTracks(): Flow<List<LocalTrackRow>>

    @Query("SELECT * FROM local_tracks ORDER BY artist COLLATE NOCASE ASC, title COLLATE NOCASE ASC")
    abstract fun getAllTracks(): List<LocalTrackRow>

    @Query("SELECT * FROM local_tracks WHERE folderUri = :folderUri")
    abstract fun getTracksInFolder(folderUri: String): List<LocalTrackRow>

    @Query("SELECT * FROM local_tracks WHERE id = :id LIMIT 1")
    abstract fun findById(id: String): LocalTrackRow?

    @Query("DELETE FROM local_tracks WHERE folderUri = :folderUri")
    abstract fun deleteTracksInFolder(folderUri: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun insertTracks(rows: List<LocalTrackRow>)

    @Transaction
    open fun replaceFolderTracks(folderUri: String, rows: List<LocalTrackRow>, scannedAtMs: Long) {
        deleteTracksInFolder(folderUri)
        if (rows.isNotEmpty()) insertTracks(rows)
        updateFolderScanStats(folderUri, scannedAtMs, rows.size)
    }
}

@Dao
internal abstract class DuetPlaylistDao {
    @Query("SELECT * FROM duet_playlists ORDER BY updatedAtMs DESC")
    abstract fun observePlaylists(): Flow<List<DuetPlaylistRow>>

    @Query("SELECT * FROM duet_playlists ORDER BY updatedAtMs DESC")
    abstract fun getPlaylists(): List<DuetPlaylistRow>

    @Query("SELECT * FROM duet_playlist_tracks ORDER BY playlistId, position")
    abstract fun observeAllPlaylistTracks(): Flow<List<DuetPlaylistTrackRow>>

    @Query("SELECT * FROM duet_playlist_tracks WHERE playlistId = :playlistId ORDER BY position")
    abstract fun getTracks(playlistId: String): List<DuetPlaylistTrackRow>

    @Query("SELECT COALESCE(MAX(position), -1) FROM duet_playlist_tracks WHERE playlistId = :playlistId")
    protected abstract fun maxPosition(playlistId: String): Int

    @Insert
    abstract fun upsertPlaylist(playlist: DuetPlaylistRow)

    @Query("UPDATE duet_playlists SET title = :title, updatedAtMs = :updatedAtMs WHERE id = :id")
    abstract fun renamePlaylist(id: String, title: String, updatedAtMs: Long): Int

    @Query("UPDATE duet_playlists SET updatedAtMs = :updatedAtMs WHERE id = :id")
    abstract fun touchPlaylist(id: String, updatedAtMs: Long)

    @Query("DELETE FROM duet_playlists WHERE id = :id")
    abstract fun deletePlaylist(id: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract fun insertTrackIgnore(row: DuetPlaylistTrackRow): Long

    @Query("DELETE FROM duet_playlist_tracks WHERE playlistId = :playlistId AND trackKey = :trackKey")
    protected abstract fun removeTrackRaw(playlistId: String, trackKey: String): Int

    @Query("DELETE FROM duet_playlist_tracks WHERE playlistId = :playlistId")
    protected abstract fun clearTracksRaw(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract fun insertTracksReplace(rows: List<DuetPlaylistTrackRow>)

    @Transaction
    open fun createWithTracks(playlist: DuetPlaylistRow, rows: List<DuetPlaylistTrackRow>): Int {
        upsertPlaylist(playlist)
        val count = addTracks(playlist.id, rows, playlist.updatedAtMs)
        check(count == rows.distinctBy { it.trackKey }.size) { "Incomplete playlist" }
        return count
    }

    @Transaction
    open fun addTracks(playlistId: String, tracks: List<DuetPlaylistTrackRow>, nowMs: Long): Int {
        var pos = maxPosition(playlistId) + 1
        var added = 0
        for (row in tracks) {
            val inserted = insertTrackIgnore(row.copy(playlistId = playlistId, position = pos))
            if (inserted != -1L) {
                pos++
                added++
            }
        }
        if (added > 0) touchPlaylist(playlistId, nowMs)
        return added
    }

    @Transaction
    open fun removeTrackAndReindex(playlistId: String, trackKey: String, nowMs: Long) {
        check(removeTrackRaw(playlistId, trackKey) == 1)
        val remaining = getTracks(playlistId).mapIndexed { idx, r -> r.copy(position = idx) }
        clearTracksRaw(playlistId)
        if (remaining.isNotEmpty()) insertTracksReplace(remaining)
        touchPlaylist(playlistId, nowMs)
    }

    @Transaction
    open fun moveTrack(playlistId: String, trackKey: String, delta: Int, nowMs: Long) {
        val list = getTracks(playlistId).toMutableList()
        val fromIndex = list.indexOfFirst { it.trackKey == trackKey }
        val toIndex = fromIndex + delta
        require((delta == -1 || delta == 1) && fromIndex >= 0 && toIndex in list.indices)
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        val reindexed = list.mapIndexed { idx, r -> r.copy(position = idx) }
        clearTracksRaw(playlistId)
        insertTracksReplace(reindexed)
        touchPlaylist(playlistId, nowMs)
    }
}

internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue_state` (`id` INTEGER NOT NULL, `currentIndex` INTEGER NOT NULL, `positionMs` INTEGER NOT NULL, `yandexOwner` TEXT, `vkOwner` TEXT, `itemCount` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue_items` (`position` INTEGER NOT NULL, `queueId` INTEGER NOT NULL, `mediaKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, PRIMARY KEY(`position`), FOREIGN KEY(`queueId`) REFERENCES `queue_state`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_queue_items_queueId_position` ON `queue_items` (`queueId`, `position`)"
        )
    }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `liked_tracks` ADD COLUMN `available` INTEGER NOT NULL DEFAULT 1")
    }
}

internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `liked_tracks` ADD COLUMN `coverUrl` TEXT")
        db.execSQL("ALTER TABLE `queue_items` ADD COLUMN `coverUrl` TEXT")
        db.execSQL("ALTER TABLE `queue_state` ADD COLUMN `repeatMode` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `queue_state` ADD COLUMN `shuffleEnabled` INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue_original_items` (`position` INTEGER NOT NULL, `queueId` INTEGER NOT NULL, `mediaKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `coverUrl` TEXT, PRIMARY KEY(`position`), FOREIGN KEY(`queueId`) REFERENCES `queue_state`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_queue_original_items_queueId_position` ON `queue_original_items` (`queueId`, `position`)"
        )
    }
}

internal val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `play_history` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`mediaKey` TEXT NOT NULL, " +
                "`service` TEXT NOT NULL, " +
                "`trackId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`artist` TEXT NOT NULL, " +
                "`durationMs` INTEGER NOT NULL, " +
                "`listenedMs` INTEGER NOT NULL, " +
                "`coverUrl` TEXT, " +
                "`playedAtMs` INTEGER NOT NULL, " +
                "`origin` TEXT NOT NULL, " +
                "`rescuedFrom` TEXT)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_play_history_playedAtMs` ON `play_history` (`playedAtMs`)"
        )
    }
}

internal val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `downloaded_tracks` (" +
                "`trackKey` TEXT NOT NULL, " +
                "`mediaKey` TEXT NOT NULL, " +
                "`service` TEXT NOT NULL, " +
                "`trackId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`artist` TEXT NOT NULL, " +
                "`durationMs` INTEGER NOT NULL, " +
                "`albumId` TEXT, " +
                "`coverUrl` TEXT, " +
                "`coverLocalPath` TEXT, " +
                "`lyricsPath` TEXT, " +
                "`fileUri` TEXT NOT NULL, " +
                "`relativePath` TEXT NOT NULL, " +
                "`sizeBytes` INTEGER NOT NULL, " +
                "`status` TEXT NOT NULL, " +
                "`error` TEXT, " +
                "`addedAtMs` INTEGER NOT NULL, " +
                "`completedAtMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`trackKey`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloaded_tracks_mediaKey` ON `downloaded_tracks` (`mediaKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloaded_tracks_status` ON `downloaded_tracks` (`status`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `local_folders` (" +
                "`treeUri` TEXT NOT NULL, " +
                "`displayName` TEXT NOT NULL, " +
                "`mode` TEXT NOT NULL, " +
                "`addedAtMs` INTEGER NOT NULL, " +
                "`lastScannedMs` INTEGER NOT NULL, " +
                "`trackCount` INTEGER NOT NULL, " +
                "PRIMARY KEY(`treeUri`))"
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `local_tracks` (" +
                "`id` TEXT NOT NULL, " +
                "`folderUri` TEXT NOT NULL, " +
                "`fileUri` TEXT NOT NULL, " +
                "`fileName` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`artist` TEXT NOT NULL, " +
                "`album` TEXT, " +
                "`durationMs` INTEGER NOT NULL, " +
                "`sizeBytes` INTEGER NOT NULL, " +
                "`lastModifiedMs` INTEGER NOT NULL, " +
                "`hasEmbeddedArt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`folderUri`) REFERENCES `local_folders`(`treeUri`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_tracks_folderUri` ON `local_tracks` (`folderUri`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_local_tracks_fileUri` ON `local_tracks` (`fileUri`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `duet_playlists` (" +
                "`id` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`createdAtMs` INTEGER NOT NULL, " +
                "`updatedAtMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))"
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `duet_playlist_tracks` (" +
                "`playlistId` TEXT NOT NULL, " +
                "`trackKey` TEXT NOT NULL, " +
                "`position` INTEGER NOT NULL, " +
                "`service` TEXT NOT NULL, " +
                "`trackId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`artist` TEXT NOT NULL, " +
                "`durationMs` INTEGER NOT NULL, " +
                "`albumId` TEXT, " +
                "`coverUrl` TEXT, " +
                "`localUri` TEXT, " +
                "PRIMARY KEY(`playlistId`, `trackKey`), " +
                "FOREIGN KEY(`playlistId`) REFERENCES `duet_playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_duet_playlist_tracks_playlistId_position` ON `duet_playlist_tracks` (`playlistId`, `position`)")
    }
}

internal val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE queue_items ADD COLUMN occurrence INTEGER")
        db.execSQL("ALTER TABLE queue_original_items ADD COLUMN occurrence INTEGER")
    }
}

@Database(
    entities = [
        LibraryRow::class,
        LikedRow::class,
        QueueStateRow::class,
        QueueItemRow::class,
        QueueOriginalItemRow::class,
        PlayHistoryRow::class,
        DownloadedTrackRow::class,
        LocalFolderRow::class,
        LocalTrackRow::class,
        DuetPlaylistRow::class,
        DuetPlaylistTrackRow::class
    ],
    version = 7,
    exportSchema = true
)
internal abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun queue(): QueueDao
    abstract fun history(): HistoryDao
    abstract fun downloads(): DownloadDao
    abstract fun localAudio(): LocalAudioDao
    abstract fun duetPlaylists(): DuetPlaylistDao

    companion object {
        @Volatile private var instance: LibraryDatabase? = null

        fun open(context: Context): LibraryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LibraryDatabase::class.java, "library.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build().also { instance = it }
        }
    }
}

// Clearing history must run after previously submitted playback events.
internal val historyDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
