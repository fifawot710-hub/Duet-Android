package app.duet.mobile

import androidx.media3.common.Player
import app.duet.mobile.core.*
import app.duet.mobile.downloads.downloadFailureText
import app.duet.mobile.playback.*
import app.duet.mobile.queue.unshuffleQueue
import app.duet.mobile.ui.player.showsPause
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AuditRegressionTest : LocalizedTest() {
    @Test fun cancelDuringFeedbackCannotLaunchOldWave() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val seed = Track(Source.YANDEX, "100", "Song", "Artist", 180000)
        val engine = WaveEngine({ setOf(Source.YANDEX) }, { listOf(seed) }, { emptyList() },
            { _, _, _ -> gate.complete(Unit); awaitCancellation() })
        var delivered = false
        val job = launch {
            engine.start(WaveMode.YANDEX)
            delivered = true
        }
        withTimeout(3000) { gate.await() }
        job.cancel()
        engine.stop()
        job.join()
        assertFalse(delivered)
        assertFalse(engine.status.active)
    }

    @Test fun pauseIsAvailableBeforeFirstSoundButNotAfterEnd() {
        assertTrue(showsPause(true, Player.STATE_BUFFERING))
        assertTrue(showsPause(true, Player.STATE_READY))
        assertFalse(showsPause(false, Player.STATE_BUFFERING))
        assertFalse(showsPause(true, Player.STATE_ENDED))
        assertFalse(showsPause(true, Player.STATE_IDLE))
    }

    @Test fun differentScriptsAndBoundariesArePreserved() {
        val first = Track(Source.YANDEX, "100", "春", "TEST", 180000)
        val second = Track(Source.VK, "1_10", "秋", "TEST", 181000)
        assertNull(pickTwinTrack(first.title, first.artist, first.duration, listOf(second)))
        assertEquals(listOf(first, second), deduplicateTracks(listOf(first, second), emptySet(),
            DuplicatePriority.YANDEX_FIRST).tracks)
        assertEquals("", trackMatchKey("name", "!!!"))
        assertNotEquals(trackMatchKey("a", "bc"), trackMatchKey("ab", "c"))
        assertEquals(trackMatchKey("CAFÉ", "春"), trackMatchKey("cafe\u0301", "春"))
    }

    @Test fun restoreSameOccurrenceEvenWhenDuplicatesMovedOrRemoved() {
        val original = listOf("A1", "B", "A2", "C")
        val shuffled = listOf("B", "A1", "C", "A2")
        assertEquals(original to 2, unshuffleQueue(original, shuffled, 3) { it.take(1) })
        assertEquals(original to 2, unshuffleQueue(original, listOf("A2", "C", "B", "A1"), 0) { it })
        assertEquals(listOf("B", "A2", "C", "A3") to 1,
            unshuffleQueue(original, listOf("A3", "A2", "C", "B"), 1) { it })
    }

    @Test fun englishLabelsAndPluralForms() {
        try {
            AppStrings.catalog = HostCatalog(true)
            assertEquals("File removed from device", downloadFailureText("Файл удалён с устройства"))
            assertEquals("File removed from device", downloadFailureText("MISSING"))
            assertEquals("Yandex", Source.YANDEX.label)
            assertEquals("Tracks", SearchCategory.TRACKS.label)
            assertEquals("1 track", appCount(R.plurals.count_tracks, 1))
            assertEquals("21 tracks", appCount(R.plurals.count_tracks, 21))
            assertEquals("Updated 5 min ago", appText(R.string.msg_updated_min_ago, 5))
        } finally { AppStrings.catalog = HostCatalog.ru }
        assertEquals("Яндекс", Source.YANDEX.label)
    }
}
