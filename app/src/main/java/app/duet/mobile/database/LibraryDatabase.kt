package app.duet.mobile.database

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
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
    val coverUrl: String? = null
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
    val coverUrl: String? = null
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
            restored.add(PersistedQueueItem(row.mediaKey, row.title, row.artist, row.durationMs.coerceAtLeast(0L), row.coverUrl))
        }
        val rawOriginal = originalItems()
        val original = if (header.shuffleEnabled && rawOriginal.isNotEmpty()) {
            val out = ArrayList<PersistedQueueItem>(rawOriginal.size)
            for (i in rawOriginal.indices) {
                val row = rawOriginal[i]
                if (row.position != i || itemService(row.mediaKey) == null) break
                out.add(PersistedQueueItem(row.mediaKey, row.title, row.artist, row.durationMs.coerceAtLeast(0L), row.coverUrl))
            }
            if (out.size == rawOriginal.size) out else emptyList()
        } else emptyList()

        return QueueSnapshot(
            items = restored,
            currentIndex = header.currentIndex.coerceIn(0, restored.lastIndex),
            positionMs = header.positionMs.coerceAtLeast(0L),
            yandexOwner = header.yandexOwner?.takeIf { it.isNotBlank() },
            vkOwner = header.vkOwner?.takeIf { it.isNotBlank() },
            updatedAtMs = header.updatedAtMs,
            repeatMode = header.repeatMode,
            shuffleEnabled = header.shuffleEnabled,
            originalItems = original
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
                coverUrl = item.coverUrl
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
                    coverUrl = item.coverUrl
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

@Database(
    entities = [
        LibraryRow::class,
        LikedRow::class,
        QueueStateRow::class,
        QueueItemRow::class,
        QueueOriginalItemRow::class,
        PlayHistoryRow::class
    ],
    version = 5,
    exportSchema = true
)
internal abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun queue(): QueueDao
    abstract fun history(): HistoryDao

    companion object {
        @Volatile private var instance: LibraryDatabase? = null

        fun open(context: Context): LibraryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LibraryDatabase::class.java, "library.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build().also { instance = it }
        }
    }
}
