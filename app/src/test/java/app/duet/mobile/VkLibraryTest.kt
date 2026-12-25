package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.LibraryIssue
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.database.LibraryPart
import app.duet.mobile.database.LibraryRepository
import app.duet.mobile.database.LibraryStore
import app.duet.mobile.sources.vk.VkAudioPage
import app.duet.mobile.sources.vk.loadVkLibrary
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VkLibraryTest {
    private fun rows(offset: Int, size: Int) = List(size) {
        Track(Source.VK, "1_" + (offset + it + 1), "Same song", "Tests", 1000)
    }

    private fun listing(total: Int, missing: Int = 0) = runBlocking {
        loadVkLibrary({}) { offset ->
            VkAudioPage(rows(offset, (total - missing - offset).coerceIn(0, 200)), total)
        }
    }

    @Test fun smallDifferencesPersistAndNewConfirmedTotalCanShrink() = runBlocking {
        var saved = rows(0, 2055)
        val store = object : LibraryStore {
            override fun read(owner: LibraryOwner) = saved
            override fun replace(owner: LibraryOwner, tracks: List<Track>) { saved = tracks }
        }
        val repo = LibraryRepository(store)
        val owner = LibraryOwner.from(Source.VK, "test")
        lateinit var shown: LibraryPart
        suspend fun refresh(total: Int, missing: Int) {
            repo.refresh(Source.VK, owner, null, { listing(total, missing) }) { shown = it }
        }
        refresh(2055, 1)
        assertNull(shown.issue)
        assertEquals(rows(0, 2054), saved)
        refresh(2055, 15)
        assertEquals(rows(0, 2040), saved)
        refresh(2055, 1555)
        assertEquals(LibraryIssue.INCOMPLETE, shown.issue)
        assertEquals(rows(0, 2040), saved)
        refresh(1755, 0)
        assertEquals(rows(0, 1755), saved)
        assertNull(shown.issue)
    }

    @Test fun emptySmallAndExactTwoPercentBoundary() {
        assertTrue(listing(0).complete)
        assertTrue(listing(1).complete)
        assertFalse(listing(1, 1).complete)
        assertTrue(listing(1000, 20).complete)
        assertFalse(listing(1000, 21).complete)
        assertFalse(listing(12001).complete)
    }

    @Test fun emptyTailIsRetriedEvenWhenWithinTolerance() = runBlocking {
        var tailCalls = 0
        val result = loadVkLibrary({}) { offset ->
            if (offset == 2000) tailCalls++
            VkAudioPage(rows(offset, if (offset == 2000) 0 else 200), 2001)
        }
        assertEquals(3, tailCalls)
        assertFalse(result.complete)
    }

    @Test fun oneFailedPageRecoversWithoutDuplicatingOrReordering() = runBlocking {
        var calls = 0
        val result = loadVkLibrary({}) { offset ->
            if (offset == 200 && ++calls < 3) throw IOException()
            VkAudioPage(rows(offset, 200), 600)
        }
        assertTrue(result.complete)
        assertEquals(3, calls)
        assertEquals(rows(0, 600), result.tracks)
    }

    @Test fun exhaustedRequestsDoNotMasqueradeAsEmpty() {
        var calls = 0
        assertThrows(IOException::class.java) {
            runBlocking { loadVkLibrary({}) { calls++; throw IOException() } }
        }
        assertEquals(3, calls)
    }

    @Test fun duplicatePageOrChangingTotalCannotPass() = runBlocking {
        val repeated = loadVkLibrary({}) { offset ->
            VkAudioPage(rows(if (offset == 10000) 0 else offset, 200), 10200)
        }
        assertFalse(repeated.complete)
        val changed = loadVkLibrary({}) { offset ->
            VkAudioPage(rows(offset, 200), if (offset == 0) 400 else 401)
        }
        assertFalse(changed.complete)
    }
}
