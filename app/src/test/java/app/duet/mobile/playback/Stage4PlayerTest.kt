package app.duet.mobile.playback

import androidx.media3.common.Player
import app.duet.mobile.core.Source
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.database.PersistedQueueItem
import app.duet.mobile.database.QueueSnapshot
import app.duet.mobile.database.QueueStore
import app.duet.mobile.queue.QueueContent
import app.duet.mobile.queue.QueuePlayerPort
import app.duet.mobile.queue.QueueStateController
import app.duet.mobile.queue.nextPrefetchIndex
import app.duet.mobile.queue.shuffleQueue
import app.duet.mobile.queue.unshuffleQueue
import app.duet.mobile.sources.yandex.yandexCoverUrl
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Stage4PlayerTest {
    @Test fun shufflePinsCurrentAtZeroWithoutRepeatsAndUnshuffleRestoresOrder() {
        val original = List(100) { i -> "yandex/${i + 1}" }
        val shuffled = shuffleQueue(original, currentIndex = 42, random = Random(12345))

        assertEquals(100, shuffled.size)
        assertEquals("yandex/43", shuffled[0])
        assertEquals(original.toSet(), shuffled.toSet())
        assertNotEquals(original, shuffled)

        // Simulate removing one track and appending one newly queued track while shuffled.
        val modified = shuffled.filter { it != "yandex/10" } + "vk/-7_99"
        val currentIdx = modified.indexOf("yandex/77")
        val (restored, restoredIdx) = unshuffleQueue(original, modified, currentIdx) { it }

        assertEquals(modified.size, restored.size)
        assertFalse("yandex/10" in restored)
        assertEquals("vk/-7_99", restored.last())
        assertEquals("yandex/77", restored[restoredIdx])
        // Relative order of original surviving items is strictly preserved.
        val origFiltered = original.filter { it != "yandex/10" }
        assertEquals(origFiltered, restored.dropLast(1))
    }

    @Test fun nextPrefetchIndexRespectsRepeatModesAndBoundaries() {
        assertEquals(1, nextPrefetchIndex(0, 10, Player.REPEAT_MODE_OFF))
        assertNull(nextPrefetchIndex(9, 10, Player.REPEAT_MODE_OFF))
        assertEquals(0, nextPrefetchIndex(9, 10, Player.REPEAT_MODE_ALL))
        assertNull(nextPrefetchIndex(0, 10, Player.REPEAT_MODE_ONE))
        assertNull(nextPrefetchIndex(0, 1, Player.REPEAT_MODE_ALL))
    }

    @Test fun streamCatalogPrefetchIsOneShotAndRespectsTtlAndServiceClear() {
        var clock = 1_000L
        var calls = 0
        val catalog = StreamCatalog(nowMs = { clock }, prefetchTtlMs = 60_000L) { key ->
            calls++
            "https://cdn.example.invalid/$key?v=$calls"
        }

        // Prefetch resolves once; onOpen consumes it with zero extra resolve calls.
        assertTrue(catalog.prefetch("yandex/1"))
        assertEquals(1, calls)
        assertEquals("https://cdn.example.invalid/yandex/1?v=1", catalog.onOpen("duet://yandex/1"))
        assertEquals(1, calls)

        // Second open (retry) resolves fresh URL.
        assertEquals("https://cdn.example.invalid/yandex/1?v=2", catalog.onOpen("duet://yandex/1"))
        assertEquals(2, calls)

        // Expired prefetch resolves fresh URL.
        assertTrue(catalog.prefetch("vk/-1_2"))
        assertEquals(3, calls)
        clock += 70_000L
        assertEquals("https://cdn.example.invalid/vk/-1_2?v=4", catalog.onOpen("duet://vk/-1_2"))
        assertEquals(4, calls)

        // Clearing VK evicts VK prefetch while keeping Yandex prefetch intact.
        assertTrue(catalog.prefetch("yandex/5"))
        assertTrue(catalog.prefetch("vk/-1_9"))
        assertEquals(6, calls)
        catalog.clearService(Source.VK)
        assertEquals("https://cdn.example.invalid/yandex/5?v=5", catalog.onOpen("duet://yandex/5"))
        assertEquals(6, calls)
        assertEquals("https://cdn.example.invalid/vk/-1_9?v=7", catalog.onOpen("duet://vk/-1_9"))
        assertEquals(7, calls)
    }

    @Test fun sleepTimerPausesAfterTrackAndCanBeCancelled() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var pauses = 0
        val states = mutableListOf<SleepTimerState>()
        val timer = SleepTimerController(
            scope = scope,
            onPause = { pauses++ },
            onStateChanged = { states.add(it) },
            nowMs = { 10_000L }
        )

        timer.setAfterTrack()
        assertTrue(timer.state.afterTrack)
        timer.onTrackEndedAuto()
        assertEquals(1, pauses)
        assertFalse(timer.state.active)

        // Second auto transition does not pause again.
        timer.onTrackEndedAuto()
        assertEquals(1, pauses)

        timer.setMinutes(30)
        assertEquals(10_000L + 30 * 60_000L, timer.state.endAtMs)
        timer.cancel()
        assertFalse(timer.state.active)
        assertEquals(1, pauses)
        scope.cancel()
    }

    @Test fun yandexCoverUrlNormalizesTemplateToHttps() {
        assertEquals(
            "https://avatars.yandex.net/get-music-content/1/2/400x400",
            yandexCoverUrl("avatars.yandex.net/get-music-content/1/2/%%")
        )
        assertEquals(
            "https://avatars.yandex.net/get-music-content/1/2/400x400",
            yandexCoverUrl("http://avatars.yandex.net/get-music-content/1/2/%%")
        )
        assertNull(yandexCoverUrl(""))
        assertNull(yandexCoverUrl(null))
    }

    @Test fun queuePersistenceRestoresRepeatModeShuffleOrderAndCovers() = runBlocking {
        val ownerY = requireNotNull(LibraryOwner.from(Source.YANDEX, "ya-stage4"))
        val orig = listOf(
            PersistedQueueItem("yandex/1", "A", "Art", 180_000L, "https://img.example.invalid/1.jpg"),
            PersistedQueueItem("yandex/2", "B", "Art", 190_000L, "https://img.example.invalid/2.jpg"),
            PersistedQueueItem("yandex/3", "C", "Art", 200_000L, "https://img.example.invalid/3.jpg")
        )
        val shuffled = listOf(orig[1], orig[2], orig[0])

        var saved: QueueSnapshot? = null
        val store = object : QueueStore {
            override fun read(): QueueSnapshot? = saved
            override fun replace(snapshot: QueueSnapshot) { saved = snapshot }
            override fun updatePosition(currentIndex: Int, positionMs: Long, updatedAtMs: Long) {
                saved = saved?.copy(currentIndex = currentIndex, positionMs = positionMs, updatedAtMs = updatedAtMs)
            }
            override fun updateModes(repeatMode: Int, shuffleEnabled: Boolean, updatedAtMs: Long) {
                saved = saved?.copy(repeatMode = repeatMode, shuffleEnabled = shuffleEnabled, updatedAtMs = updatedAtMs)
            }
            override fun clear() { saved = null }
        }

        // Session 1: persist shuffled order + REPEAT_MODE_ALL.
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var liveItems: QueueContent = QueueContent.Persistable(shuffled)
        var liveRepeat = Player.REPEAT_MODE_ALL
        val port1 = object : QueuePlayerPort {
            override fun readContent() = liveItems
            override fun currentIndex() = 0
            override fun currentPositionMs() = 42_000L
            override fun isPlaying() = false
            override fun repeatMode() = liveRepeat
            override fun reconcile(items: List<PersistedQueueItem>, current: Int) = error("Unexpected partial restore")
            override fun restorePaused(items: List<PersistedQueueItem>, startIndex: Int, positionMs: Long, repeatMode: Int) {}
        }
        val ctl1 = QueueStateController(store, port1, scope1, ioDispatcher = Dispatchers.Unconfined)
        ctl1.onSessionsUpdated(mapOf(Source.YANDEX to ownerY), initialized = true)
        ctl1.beginShuffleMutation(enabled = true, originalOrder = orig)
        ctl1.endShuffleMutationAndPersist()
        delay(50)
        scope1.cancel()

        assertEquals(Player.REPEAT_MODE_ALL, saved!!.repeatMode)
        assertTrue(saved!!.shuffleEnabled)
        assertEquals(orig, saved!!.originalItems)
        assertEquals("https://img.example.invalid/2.jpg", saved!!.items[0].coverUrl)

        // Session 2: cold restart restores repeatMode, shuffleEnabled, originalItems and covers.
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var restoredRepeat = -1
        var restoredItems: List<PersistedQueueItem> = emptyList()
        var shuffleBroadcast = false
        val port2 = object : QueuePlayerPort {
            override fun readContent() = if (restoredItems.isEmpty()) QueueContent.Empty else QueueContent.Persistable(restoredItems)
            override fun currentIndex() = 0
            override fun currentPositionMs() = 42_000L
            override fun isPlaying() = false
            override fun repeatMode() = restoredRepeat
            override fun reconcile(items: List<PersistedQueueItem>, current: Int) = error("Unexpected partial restore")
            override fun restorePaused(items: List<PersistedQueueItem>, startIndex: Int, positionMs: Long, repeatMode: Int) {
                restoredItems = items
                restoredRepeat = repeatMode
            }
        }
        val ctl2 = QueueStateController(
            store, port2, scope2, ioDispatcher = Dispatchers.Unconfined,
            onShuffleChanged = { shuffleBroadcast = it }
        )
        ctl2.onSessionsUpdated(mapOf(Source.YANDEX to ownerY), initialized = true)
        delay(50)

        assertEquals(Player.REPEAT_MODE_ALL, restoredRepeat)
        assertTrue(shuffleBroadcast)
        assertTrue(ctl2.isShuffleEnabled)
        assertEquals(orig, ctl2.originalItemsForUnshuffle)
        assertEquals(shuffled, restoredItems)
        scope2.cancel()
    }

    @Test fun exportedSchemasKeepV1ToV3AndDefineV4() {
        val dir = listOf(
            File("schemas/app.duet.mobile.database.LibraryDatabase"),
            File("app/schemas/app.duet.mobile.database.LibraryDatabase")
        ).first { it.isDirectory }
        assertTrue(File(dir, "1.json").readText().contains("\"version\": 1"))
        assertTrue(File(dir, "2.json").readText().contains("\"version\": 2"))
        assertTrue(File(dir, "3.json").readText().contains("\"version\": 3"))
        val v4 = File(dir, "4.json").readText()
        assertTrue(v4.contains("\"version\": 4"))
        assertTrue(v4.contains("\"tableName\": \"queue_original_items\""))
        assertTrue(v4.contains("`coverUrl` TEXT"))
        assertTrue(v4.contains("`repeatMode` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(v4.contains("`shuffleEnabled` INTEGER NOT NULL DEFAULT 0"))
    }
}
