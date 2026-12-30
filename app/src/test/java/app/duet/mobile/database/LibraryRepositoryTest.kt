package app.duet.mobile.database

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryRepositoryTest {
    private val source = Source.YANDEX
    private val owner = requireNotNull(LibraryOwner.from(source, "account-a"))
    private val a = Track(source, "20", "Река", "Автор", 7000)
    private val b = a.copy(id = "10", albumId = "32")

    private class Store : LibraryStore {
        var failRead = false
        var failWrite = false
        var reads = 0
        var writes = 0
        val rows = mutableMapOf<LibraryOwner, List<Track>>()
        override fun read(owner: LibraryOwner): List<Track>? {
            reads++
            check(!failRead)
            return rows[owner]
        }
        override fun replace(owner: LibraryOwner, tracks: List<Track>) {
            check(!failWrite)
            writes++
            rows[owner] = tracks
        }
    }

    private val store = Store()
    private val repository = LibraryRepository(store)
    private val shown = mutableListOf<LibraryPart>()

    private suspend fun refresh(
        user: LibraryOwner? = owner, previous: List<Track>? = null, load: suspend () -> FetchedLibrary
    ) {
        repository.refresh(source, user, previous, load) { shown.add(it) }
    }

    @Test fun offlineUsesOnlyVerifiedOwnerCacheAndNeverFetchesOrWrites() = runBlocking {
        store.rows[owner] = listOf(a)
        var calls = 0
        for (user in listOf(owner, LibraryOwner.from(source, "account-b"))) {
            repository.refresh(source, user, null, null, cacheOnly = true,
                fetch = { calls++; FetchedLibrary(listOf(b)) }, show = shown::add)
        }
        assertEquals(0, calls)
        assertEquals(0, store.writes)
        assertEquals(listOf(a), shown.single().tracks)
    }

    @Test fun neverUsesNamesOrOneAnonymousBucket() {
        assertNull(LibraryOwner.from(source, " "))
        assertNull(LibraryOwner.from(source, null))
        assertEquals(owner, LibraryOwner.from(source, "account-a"))
        assertNotEquals(owner.key, LibraryOwner.from(Source.VK, "account-a")!!.key)
        assertFalse(owner.key.contains("account-a"))
    }

    @Test fun noCrossAccountReplayAfterNetworkFailure() = runBlocking {
        store.rows[owner] = listOf(a)
        refresh(LibraryOwner.from(source, "account-b")) { error("offline") }
        assertEquals(LibraryPart(emptyList(), LibraryIssue.NETWORK), shown.single())
        assertEquals(0, store.writes)
    }

    @Test fun unverifiedOwnerIsMemoryOnly() = runBlocking {
        refresh(null) { FetchedLibrary(listOf(b)) }
        assertEquals(LibraryPart(listOf(b), LibraryIssue.NO_OWNER), shown.single())
        assertEquals(0, store.writes + store.reads)
    }

    @Test fun identitiesAndOrderWinOverEqualTitles() = runBlocking {
        store.rows[owner] = listOf(a)
        refresh {
            assertEquals(listOf(a), shown.single().tracks)
            FetchedLibrary(listOf(b, a, b.copy(title = "Duplicate")))
        }
        assertEquals(listOf(b, a), store.rows[owner])
        refresh { FetchedLibrary(listOf(b, a)) }
        assertEquals(1, store.writes)
        refresh { FetchedLibrary(listOf(a, b)) }
        assertEquals(listOf(a, b), store.rows[owner])
        assertEquals(2, store.writes)
    }

    @Test fun emptyResponseRequiresConfirmedSuccess() = runBlocking {
        store.rows[owner] = listOf(a)
        refresh { FetchedLibrary(emptyList(), complete = false) }
        assertEquals(LibraryPart(listOf(a), LibraryIssue.INCOMPLETE), shown.last())
        assertEquals(0, store.writes)
        refresh { FetchedLibrary(emptyList()) }
        assertEquals(emptyList<Track>(), store.rows[owner])
        assertEquals(1, store.writes)
    }

    @Test fun wrongServiceCannotReplaceGoodCopy() = runBlocking {
        store.rows[owner] = listOf(a)
        refresh { FetchedLibrary(listOf(Track(Source.VK, "1_2", "Тест", "Кто", 20))) }
        assertEquals(listOf(a), shown.last().tracks)
        assertEquals(0, store.writes)
    }

    @Test fun failedSaveStillShowsLiveResultAndRetryPersistsIt() = runBlocking {
        store.rows[owner] = listOf(a)
        store.failWrite = true
        refresh { FetchedLibrary(listOf(b)) }
        assertEquals(LibraryPart(listOf(b), LibraryIssue.STORAGE), shown.last())
        assertEquals(listOf(a), store.rows[owner])
        store.failWrite = false
        refresh(previous = listOf(b)) { FetchedLibrary(listOf(b)) }
        assertEquals(listOf(b), store.rows[owner])
        assertNull(shown.last().issue)
    }

    @Test fun failedReadDoesNotPreventFreshResult() = runBlocking {
        store.failRead = true
        refresh { FetchedLibrary(listOf(a)) }
        assertEquals(listOf(a), shown.single().tracks)
        assertEquals(LibraryIssue.STORAGE, shown.single().issue)
        assertEquals(0, store.writes)
    }

    @Test fun failedReadCannotWipeCacheEvenIfServerReportsSuccess() = runBlocking {
        val saved = List(100) { a.copy(id = it.toString()) }
        store.rows[owner] = saved
        store.failRead = true
        refresh { FetchedLibrary(emptyList()) }
        assertEquals(LibraryIssue.STORAGE, shown.last().issue)
        assertEquals(saved, store.rows[owner])
        store.failRead = false
        refresh { FetchedLibrary(emptyList()) }
        assertEquals(LibraryIssue.MASS_DROP, shown.last().issue)
        assertEquals(saved, store.rows[owner])
        assertEquals(0, store.writes)
    }

    @Test fun massDropConfirmationBelongsToOneAccountAndExactTrackSet() = runBlocking {
        val other = requireNotNull(LibraryOwner.from(source, "account-b"))
        val saved = List(100) { a.copy(id = it.toString()) }
        store.rows[owner] = saved
        store.rows[other] = saved
        val short = saved.take(70)
        refresh { FetchedLibrary(short) }
        val consent = requireNotNull(shown.last().proposal)
        suspend fun confirm(who: LibraryOwner, next: List<Track>) {
            repository.refresh(source, who, null, consent, fetch = { FetchedLibrary(next) }, show = shown::add)
        }
        confirm(other, short)
        assertEquals(LibraryIssue.MASS_DROP, shown.last().issue)
        confirm(owner, saved.takeLast(70))
        assertEquals(LibraryIssue.MASS_DROP, shown.last().issue)
        assertEquals(0, store.writes)
        confirm(owner, short)
        assertEquals(short, store.rows[owner])
        assertEquals(saved, store.rows[other])
        assertEquals(1, store.writes)
    }

    @Test fun cancelledFetchDoesNotPublishOrPersist() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<FetchedLibrary>()
        val job = launch { refresh { started.complete(Unit); pending.await() } }
        started.await()
        job.cancelAndJoin()
        pending.complete(FetchedLibrary(listOf(a)))
        assertTrue(shown.isEmpty())
        assertEquals(0, store.writes)
    }
}
