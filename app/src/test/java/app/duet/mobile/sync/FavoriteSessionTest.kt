package app.duet.mobile.sync

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.FetchedLibrary
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.sources.Account
import app.duet.mobile.sources.MusicSource
import app.duet.mobile.sources.vk.vkDeleteConfirmed
import app.duet.mobile.security.VkDislikedStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class FavoriteSessionTest {
    @get:Rule val folder = TemporaryFolder()
    private val track = Track(Source.VK, "1_20", "Test", "Artist", 123L)
    private fun user(id: String) = Account("Test", null, LibraryOwner.from(Source.VK, id))
    private var current = user("a")
    private var during: () -> Unit = {}
    private val source = object : MusicSource {
        override val id = Source.VK
        override fun isConnected() = true
        override fun getAccount() = current
        override suspend fun connect() = current
        override suspend fun disconnect() = Unit
        override suspend fun restore() = current
        override suspend fun likedTracks(known: List<Track>, force: Boolean) = FetchedLibrary(emptyList())
        override fun streamUrl(nativeId: String): String = error("No audio")
        override suspend fun setLiked(track: Track, liked: Boolean, existingCopy: Track?): Track {
            during()
            return track
        }
        override suspend fun dislike(track: Track, existingCopy: Track?) = during()
    }

    @Test fun lateLikeAndDislikeNeverReachLocalPatch() {
        for (dislike in listOf(false, true)) {
            current = user("a")
            val session = FavoriteSession(source, current)
            during = { current = user("b") }
            assertThrows(CancellationException::class.java) {
                runBlocking { session.apply(track, track, dislike) }
            }
            assertFalse(session.active())
            current = user("a")
            assertFalse(session.active())
        }
    }

    @Test fun failedRemovalIsNotSuccess() {
        val session = FavoriteSession(source, current)
        during = { throw IOException() }
        assertThrows(IOException::class.java) { runBlocking { session.apply(track, track, true) } }
        assertTrue(vkDeleteConfirmed(1))
        assertFalse(vkDeleteConfirmed(0))
        assertFalse(vkDeleteConfirmed(null))
        assertFalse(vkDeleteConfirmed(false))
    }

    @Test fun lateLocalDislikeDoesNotRepopulateClearedStore() {
        val dir = folder.newFolder()
        val store = VkDislikedStore(dir)
        store.addAll(listOf("1_20","2_30")) { true }
        assertEquals(setOf("1_20", "2_30"), VkDislikedStore(dir).snapshot())
        store.clear()
        store.addAll(listOf("1_20","2_30")) { false }
        assertTrue(VkDislikedStore(dir).snapshot().isEmpty())
    }
}
