package app.duet.mobile.sync

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.FetchedLibrary
import app.duet.mobile.database.LibraryIssue
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.database.LibraryPart
import app.duet.mobile.database.LibraryRepository
import app.duet.mobile.database.LibraryStore
import app.duet.mobile.database.isSuspiciousDrop
import app.duet.mobile.queue.playlist
import app.duet.mobile.security.AccountHintStore
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.yandex.YandexLikedRefs
import app.duet.mobile.sources.yandex.syncYandexLibrary
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncStage3Test : app.duet.mobile.LocalizedTest() {
    @get:Rule val folder = TemporaryFolder()

    private class MemoryLibraryStore : LibraryStore {
        val data = mutableMapOf<LibraryOwner, List<Track>>()
        var writes = 0
        override fun read(owner: LibraryOwner): List<Track>? = data[owner]
        override fun replace(owner: LibraryOwner, tracks: List<Track>) {
            writes++
            data[owner] = tracks
        }
    }

    @Test fun yandexFastSyncSkipsHydrationWhenUnchanged() = runBlocking {
        val known = List(50) { i -> Track(Source.YANDEX, "${i + 1}", "Трек ${i + 1}", "Автор", 180_000L) }
        var hydrateCalls = 0
        val res = syncYandexLibrary(
            known = known,
            lastRevision = 42L,
            force = false,
            fetchRefs = { YandexLikedRefs(42L, known.map { "${it.id}:10" }) },
            hydrate = {
                hydrateCalls++
                error("should not hydrate unchanged library")
            }
        )
        assertEquals(0, hydrateCalls)
        assertEquals(0, res.hydratedCount)
        assertTrue(res.library.complete)
        assertEquals(known, res.library.tracks)
    }

    @Test fun yandexFastSyncHydratesOnlyNewTracksAndDropsRemoved() = runBlocking {
        val t1 = Track(Source.YANDEX, "1", "Один", "А", 100_000L)
        val t2 = Track(Source.YANDEX, "2", "Два", "А", 100_000L)
        val t3 = Track(Source.YANDEX, "3", "Три", "А", 100_000L)
        val t4 = Track(Source.YANDEX, "4", "Новый", "Б", 200_000L, albumId = "99")
        val requested = mutableListOf<List<String>>()

        val res = syncYandexLibrary(
            known = listOf(t1, t2, t3),
            lastRevision = 10L,
            force = false,
            fetchRefs = { YandexLikedRefs(11L, listOf("4:99", "1:10", "3:12")) },
            hydrate = { missing ->
                requested.add(missing)
                listOf(t4)
            }
        )
        assertEquals(listOf(listOf("4:99")), requested)
        assertEquals(1, res.hydratedCount)
        assertTrue(res.library.complete)
        assertEquals(listOf("4", "1", "3"), res.library.tracks.map { it.id })
        assertEquals(11L, res.revision)
    }

    @Test fun yandexForcedRefreshRehydratesAllToUpdateAvailability() = runBlocking {
        val old = listOf(
            Track(Source.YANDEX, "1", "Один", "А", 100_000L, available = false),
            Track(Source.YANDEX, "2", "Два", "А", 100_000L, available = true)
        )
        val fresh = listOf(
            old[0].copy(available = true),
            old[1].copy(available = false)
        )
        val res = syncYandexLibrary(
            known = old,
            lastRevision = 10L,
            force = true,
            fetchRefs = { YandexLikedRefs(10L, listOf("1:5", "2:6")) },
            hydrate = { fresh }
        )
        assertEquals(2, res.hydratedCount)
        assertEquals(listOf(true, false), res.library.tracks.map { it.available })
    }

    @Test fun massDropSafeguardBlocksOver20PercentDropAndAllowsConfirm() = runBlocking {
        assertFalse(isSuspiciousDrop(10, 0)) // Small library (<20) not blocked.
        assertFalse(isSuspiciousDrop(100, 80)) // Exactly 20% drop is allowed.
        assertTrue(isSuspiciousDrop(100, 79)) // 21% drop triggers safeguard.
        assertTrue(isSuspiciousDrop(2055, 0)) // Empty server glitch triggers safeguard.

        val owner = requireNotNull(LibraryOwner.from(Source.VK, "vk-guard"))
        val store = MemoryLibraryStore()
        val initial = List(100) { i -> Track(Source.VK, "-1_${i + 1}", "T$i", "A", 180_000L) }
        store.data[owner] = initial
        val repo = LibraryRepository(store)

        val shown = mutableListOf<LibraryPart>()
        // Glitch returns 0 tracks -> keep initial 100 and report MASS_DROP.
        repo.refresh(Source.VK, owner, null, approved = null, fetch = { FetchedLibrary(emptyList()) }) {
            shown.add(it)
        }
        assertEquals(LibraryIssue.MASS_DROP, shown.last().issue)
        assertEquals(100, shown.last().tracks.size)
        assertEquals(0, store.writes)

        // 21% drop -> still blocked.
        repo.refresh(Source.VK, owner, initial, approved = null, fetch = { FetchedLibrary(initial.take(79)) }) {
            shown.add(it)
        }
        assertEquals(LibraryIssue.MASS_DROP, shown.last().issue)
        assertEquals(0, store.writes)

        // A new response requires its own confirmation.
        val first = requireNotNull(shown.last().proposal)
        repo.refresh(Source.VK, owner, initial, approved = first, fetch = { FetchedLibrary(initial.take(50)) }) {
            shown.add(it)
        }
        assertEquals(LibraryIssue.MASS_DROP, shown.last().issue)
        assertEquals(initial, store.data[owner])
        repo.refresh(Source.VK, owner, initial, approved = shown.last().proposal, fetch = { FetchedLibrary(initial.take(50)) }) {
            shown.add(it)
        }
        assertNull(shown.last().issue)
        assertEquals(50, store.data[owner]!!.size)
        assertEquals(1, store.writes)
    }

    @Test fun distinguishesAuthExpirationFromNetworkFailure() = runBlocking {
        val owner = requireNotNull(LibraryOwner.from(Source.YANDEX, "ya-auth"))
        val store = MemoryLibraryStore()
        val initial = listOf(Track(Source.YANDEX, "1", "A", "B", 100_000L))
        store.data[owner] = initial
        val repo = LibraryRepository(store)
        val shown = mutableListOf<LibraryPart>()

        repo.refresh(Source.YANDEX, owner, null, approved = null, fetch = { _ -> throw IOException("offline") }) { shown.add(it) }
        assertEquals(LibraryIssue.NETWORK, shown.last().issue)
        assertEquals(initial, shown.last().tracks)

        repo.refresh(Source.YANDEX, owner, null, approved = null, fetch = { _ -> throw SessionExpiredError(Source.YANDEX) }) { shown.add(it) }
        assertEquals(LibraryIssue.AUTH_EXPIRED, shown.last().issue)
        assertEquals(0, store.writes)
    }

    @Test fun availabilityChangeRewritesRoomSnapshot() = runBlocking {
        val owner = requireNotNull(LibraryOwner.from(Source.VK, "vk-vpn"))
        val store = MemoryLibraryStore()
        val t1 = Track(Source.VK, "-5_1", "Песня", "Исполнитель", 180_000L, available = true)
        store.data[owner] = listOf(t1)
        val repo = LibraryRepository(store)

        val shown = mutableListOf<LibraryPart>()
        repo.refresh(Source.VK, owner, null, approved = null, fetch = { _ -> FetchedLibrary(listOf(t1.copy(available = false))) }) {
            shown.add(it)
        }
        assertNull(shown.last().issue)
        assertFalse(store.data[owner]!!.single().available)
        assertEquals(1, store.writes)
    }

    @Test fun playlistExcludesUnavailableTracksAndBlocksUnavailableSelection() {
        val y1 = Track(Source.YANDEX, "1", "Я1", "А", 100_000L, available = true)
        val vOff = Track(Source.VK, "-1_1", "V скрыт", "Б", 120_000L, available = false)
        val vOn = Track(Source.VK, "-1_2", "V играет", "Б", 130_000L, available = true)
        val yOff = Track(Source.YANDEX, "2", "Я скрыт", "А", 110_000L, available = false)
        val all = listOf(y1, vOff, vOn, yOff)
        val both = Source.entries.toSet()

        assertNull(playlist(all, vOff, both))
        assertNull(playlist(all, yOff, both))
        assertNull(playlist(all, yOff, emptySet()))

        val plan = playlist(all, vOn, both)!!
        assertEquals(listOf("yandex/1", "vk/-1_2"), plan.items.map { it.key })
        assertEquals(1, plan.start)
    }

    @Test fun legacyHintCleanupRemovesCompleteAndInterruptedRecords() {
        val hint = File(folder.root, "account-VK.bin").apply { writeBytes(byteArrayOf(9, 1, 2, 3)) }
        val pending = File(folder.root, "account-VK.bin.pending").apply { writeText("test") }
        val hints = AccountHintStore(folder.root, Source.VK)
        repeat(2) { hints.clear() }
        assertFalse(hint.exists())
        assertFalse(pending.exists())
    }

    @Test fun exportedSchemasKeepV1V2AndAddV3Available() {
        val dir = listOf(
            File("schemas/app.duet.mobile.database.LibraryDatabase"),
            File("app/schemas/app.duet.mobile.database.LibraryDatabase")
        ).first { it.isDirectory }
        assertTrue(File(dir, "1.json").readText().contains("\"version\": 1"))
        assertTrue(File(dir, "2.json").readText().contains("\"version\": 2"))
        val v3 = File(dir, "3.json").readText()
        assertTrue(v3.contains("\"version\": 3"))
        assertTrue(v3.contains("`available` INTEGER NOT NULL DEFAULT 1"))
    }
}
