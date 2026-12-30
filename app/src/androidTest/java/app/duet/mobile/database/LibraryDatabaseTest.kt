package app.duet.mobile.database

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryDatabaseTest {
    @Test fun playlistEditsUseKeysAndNeverReportMissingRowsAsRemoved() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        try {
            val dao = db.duetPlaylists()
            val rows = listOf("a", "b", "c").mapIndexed { index, id ->
                DuetPlaylistTrackRow("p", "LOCAL:$id", index, "LOCAL", id, "Test", "A", 45000L)
            }
            dao.createWithTracks(DuetPlaylistRow("p", "List", 1, 1), rows)
            repeat(2) { dao.moveTrack("p", "LOCAL:c", -1, 2L) }
            assertEquals(listOf("c", "a", "b"), dao.getTracks("p").map { it.trackId })
            assertTrue(runCatching { dao.moveTrack("p", "LOCAL:c", -1, 3L) }.isFailure)
            dao.removeTrackAndReindex("p", "LOCAL:a", 4L)
            assertTrue(runCatching { dao.removeTrackAndReindex("p", "LOCAL:a", 5L) }.isFailure)
            assertEquals(listOf("c", "b"), dao.getTracks("p").map { it.trackId })
            assertEquals(listOf(0, 1), dao.getTracks("p").map { it.position })
        } finally {
            db.close()
        }
    }

    @Test fun rollbackOnPlaylistFailureAndFolderReattach() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        try {
            val dao = db.duetPlaylists()
            val list = DuetPlaylistRow("p", "List", 1, 1)
            val row = DuetPlaylistTrackRow("p", "LOCAL:a", 0, "LOCAL", "a", "Test", "A", 45000L)
            val second = row.copy(trackKey = "LOCAL:b", trackId = "b")
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_second BEFORE INSERT ON duet_playlist_tracks " +
                    "WHEN NEW.trackKey = 'LOCAL:b' BEGIN SELECT RAISE(ABORT, 'test'); END"
            )
            assertTrue(runCatching { dao.createWithTracks(list, listOf(row, second)) }.isFailure)
            assertTrue(dao.getPlaylists().isEmpty())
            assertTrue(dao.getTracks("p").isEmpty())
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_second")
            assertEquals(2, dao.createWithTracks(list, listOf(row, row, second)))
            assertEquals(listOf("a", "b"), dao.getTracks("p").map { it.trackId })
            val local = db.localAudio()
            val folder = LocalFolderRow("tree://test", "Test", "ALWAYS_IN_LIBRARY", 1, 2, 1)
            local.insertFolder(folder)
            local.replaceFolderTracks(folder.treeUri, listOf(
                LocalTrackRow("a", folder.treeUri, "content://test/a", "a.mp3", "Track", "Artist", durationMs = 45000)
            ), 2L)
            local.insertFolder(folder)
            assertNotNull(local.findById("a"))
        } finally {
            db.close()
        }
    }

    @Test fun persistedLibraryRollbackAndIsolation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-library-${UUID.randomUUID()}.db"
        fun phase(run: LibraryScenarios.() -> Unit) {
            val db = Room.databaseBuilder(app, LibraryDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
            try { LibraryScenarios(db.library()).run() } finally { db.close() }
        }
        try {
            phase { seed() }
            phase { runBlocking { reopen() } }
            phase { verify() }
        } finally {
            app.deleteDatabase(name)
        }
    }

    @Test fun migration1To2PreservesLibrariesAndPersists3000QueueItems() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-migration-${UUID.randomUUID()}.db"
        val ownerY = requireNotNull(LibraryOwner.from(Source.YANDEX, "mig-ya"))
        val ownerV = requireNotNull(LibraryOwner.from(Source.VK, "mig-vk"))
        val dbFile = app.getDatabasePath(name)
        dbFile.parentFile?.mkdirs()

        try {
            // Seed a real version-1 database directly via SQLite.
            val legacy = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
            try {
                legacy.execSQL("CREATE TABLE IF NOT EXISTS `libraries` (`service` TEXT NOT NULL, `owner` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, `trackCount` INTEGER NOT NULL, PRIMARY KEY(`service`, `owner`))")
                legacy.execSQL("CREATE TABLE IF NOT EXISTS `liked_tracks` (`service` TEXT NOT NULL, `owner` TEXT NOT NULL, `trackId` TEXT NOT NULL, `position` INTEGER NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `albumId` TEXT, PRIMARY KEY(`service`, `owner`, `trackId`), FOREIGN KEY(`service`, `owner`) REFERENCES `libraries`(`service`, `owner`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                legacy.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_liked_tracks_service_owner_position` ON `liked_tracks` (`service`, `owner`, `position`)")
                legacy.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                legacy.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '3473cfcd6fef7509a2d611a07364b160')")
                legacy.execSQL("INSERT INTO libraries VALUES ('YANDEX', ?, 1000, 1)", arrayOf(ownerY.key))
                legacy.execSQL("INSERT INTO liked_tracks VALUES ('YANDEX', ?, '777', 0, 'Сохранённый', 'Исполнитель', 180000, '99')", arrayOf(ownerY.key))
                legacy.version = 1
            } finally {
                legacy.close()
            }

            // Open with Room v6 + MIGRATION_1_2..5_6 and verify v1 library survived and all v6 tables work.
            val db1 = Room.databaseBuilder(app, LibraryDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
            try {
                assertEquals(
                    listOf(Track(Source.YANDEX, "777", "Сохранённый", "Исполнитель", 180_000L, "99", available = true)),
                    db1.library().read(ownerY)
                )
                db1.library().replace(
                    ownerV,
                    listOf(
                        Track(Source.VK, "-10_1", "Доступен", "Артист", 180_000L, available = true, coverUrl = "https://img.example.invalid/1.jpg"),
                        Track(Source.VK, "-10_2", "Под VPN", "Артист", 190_000L, available = false)
                    )
                )
                val items = List(3000) { i ->
                    if (i % 2 == 0) PersistedQueueItem("yandex/${i + 1}", "Я $i", "Артист", 180_000L, "https://img.example.invalid/$i.jpg")
                    else PersistedQueueItem("vk/-10_${i + 1}", "VK $i", "Артист", 200_000L)
                }
                db1.queue().replace(
                    QueueSnapshot(items, 486, 0L, ownerY.key, ownerV.key, 1000L, repeatMode = 2, shuffleEnabled = true, originalItems = items.reversed())
                )
                db1.queue().updatePosition(486, 103_000L, 2000L)
                db1.history().recordAndTrim(
                    PlayHistoryRow(
                        mediaKey = "yandex/777",
                        service = Source.YANDEX.name,
                        trackId = "777",
                        title = "Сохранённый",
                        artist = "Исполнитель",
                        durationMs = 180_000L,
                        listenedMs = 95_000L,
                        playedAtMs = 3000L
                    )
                )
                db1.downloads().upsert(
                    DownloadedTrackRow(
                        trackKey = "VK:-10_1",
                        mediaKey = "vk/-10_1",
                        service = Source.VK.name,
                        trackId = "-10_1",
                        title = "Доступен",
                        artist = "Артист",
                        durationMs = 180_000L,
                        fileUri = "content://media/external/audio/media/99",
                        relativePath = "Music/Duet/VK/test.mp3",
                        sizeBytes = 4_000_000L,
                        status = "DONE",
                        addedAtMs = 4000L,
                        completedAtMs = 5000L
                    )
                )
                db1.localAudio().insertFolder(LocalFolderRow("tree://rare", "Редкое", "ALWAYS_IN_LIBRARY", 1000L, 2000L, 1))
                db1.localAudio().replaceFolderTracks(
                    "tree://rare",
                    listOf(LocalTrackRow("loc1", "tree://rare", "uri://loc1", "song.mp3", "Редкий", "Артист", durationMs = 150_000L)),
                    2000L
                )
                db1.duetPlaylists().upsertPlaylist(DuetPlaylistRow("pl1", "В самолёт", 1000L, 1000L))
                db1.duetPlaylists().addTracks(
                    "pl1",
                    listOf(DuetPlaylistTrackRow("pl1", "LOCAL:loc1", 0, Source.LOCAL.name, "loc1", "Редкий", "Артист", 150_000L)),
                    2000L
                )
            } finally {
                db1.close()
            }

            // Reopen after simulated restart and verify full 3000-item snapshot, position 1:43, covers, repeat, shuffle, and v6 tables.
            val db2 = Room.databaseBuilder(app, LibraryDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
            try {
                assertEquals(1, db2.downloads().getAll().size)
                assertEquals("DONE", db2.downloads().findDoneByMediaKey("vk/-10_1")?.status)
                assertEquals(1, db2.localAudio().getFolders().size)
                assertEquals("Редкий", db2.localAudio().findById("loc1")?.title)
                assertEquals(1, db2.duetPlaylists().getPlaylists().size)
                assertEquals(1, db2.duetPlaylists().getTracks("pl1").size)
                val vkSaved = db2.library().read(ownerV)!!
                assertEquals(listOf(true, false), vkSaved.map { it.available })
                assertEquals("https://img.example.invalid/1.jpg", vkSaved[0].coverUrl)
                val restored = requireNotNull(db2.queue().read())
                assertEquals(2, restored.repeatMode)
                assertTrue(restored.shuffleEnabled)
                assertEquals(3000, restored.originalItems.size)
                assertEquals("https://img.example.invalid/486.jpg", restored.items[486].coverUrl)
                assertEquals(3000, restored.items.size)
                assertEquals(486, restored.currentIndex)
                assertEquals(103_000L, restored.positionMs)
                assertEquals("yandex/487", restored.items[486].key)
                assertEquals(ownerY.key, restored.yandexOwner)
                assertEquals(ownerV.key, restored.vkOwner)
            } finally {
                db2.close()
            }
        } finally {
            app.deleteDatabase(name)
        }
    }
}
