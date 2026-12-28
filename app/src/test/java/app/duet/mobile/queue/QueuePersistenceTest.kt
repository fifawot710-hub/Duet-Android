package app.duet.mobile.queue

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.matching
import app.duet.mobile.core.weave
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.database.PersistedQueueItem
import app.duet.mobile.database.QueueSnapshot
import app.duet.mobile.database.QueueStore
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QueuePersistenceTest {
    private val yandexA = requireNotNull(LibraryOwner.from(Source.YANDEX, "ya-user-a"))
    private val vkA = requireNotNull(LibraryOwner.from(Source.VK, "vk-user-a"))
    private val vkB = requireNotNull(LibraryOwner.from(Source.VK, "vk-user-b"))
    private val bothA = mapOf(Source.YANDEX to yandexA, Source.VK to vkA)

    private class FakeQueueStore : QueueStore {
        var snapshot: QueueSnapshot? = null
        var readCalls = 0
        var replaceCalls = 0
        var positionUpdates = 0
        var clearCalls = 0
        var readGate: CompletableDeferred<Unit>? = null

        override fun read(): QueueSnapshot? {
            readCalls++
            readGate?.let { gate -> runBlocking { gate.await() } }
            return snapshot
        }

        override fun replace(snapshot: QueueSnapshot) {
            replaceCalls++
            this.snapshot = snapshot
        }

        override fun updatePosition(currentIndex: Int, positionMs: Long, updatedAtMs: Long) {
            positionUpdates++
            val current = snapshot ?: return
            if (currentIndex in current.items.indices) {
                snapshot = current.copy(
                    currentIndex = currentIndex,
                    positionMs = positionMs,
                    updatedAtMs = updatedAtMs
                )
            }
        }

        override fun clear() {
            clearCalls++
            snapshot = null
        }
    }

    private class FakePlayerPort : QueuePlayerPort {
        var content: QueueContent = QueueContent.Empty
        var index: Int = 0
        var positionMs: Long = 0L
        var playing: Boolean = false
        var restoreCalls: Int = 0
        var streamLoads: Int = 0

        var scans = 0
        override fun readContent(): QueueContent { scans++; return content }
        override fun currentIndex(): Int = index
        override fun currentPositionMs(): Long = positionMs
        override fun isPlaying(): Boolean = playing

        override fun reconcile(items: List<PersistedQueueItem>, current: Int) {
            content = if (items.isEmpty()) QueueContent.Empty else QueueContent.Persistable(items)
            index = current
        }
        override fun restorePaused(items: List<PersistedQueueItem>, startIndex: Int, positionMs: Long, repeatMode: Int) {
            restoreCalls++
            content = QueueContent.Persistable(items)
            index = startIndex
            this.positionMs = positionMs
            playing = false
            // Never opens streams or calls prepare()/play() during restoration.
        }

        fun manualPlay() {
            val items = (content as QueueContent.Persistable).items
            require(index in items.indices)
            streamLoads++
            playing = true
        }
    }

    @Test fun delayedRetryCannotOverwriteNewServiceQueue() = runBlocking {
        val store = FakeQueueStore()
        var fail = true
        val unstable = object : QueueStore by store {
            override fun replace(snapshot: QueueSnapshot) {
                if (fail) { fail = false; error("simulated write failure") }
                store.replace(snapshot)
            }
        }
        fun player(name: String) = FakePlayerPort().apply {
            content = QueueContent.Persistable(listOf(PersistedQueueItem("local/$name", name, "A", 60000L)))
        }
        val old = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fresh = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val first = QueueStateController(unstable, player("old"), old, Dispatchers.Unconfined)
        first.onTimelineChanged()
        assertFalse(fail)
        old.cancel()
        QueueStateController(unstable, player("new"), fresh, Dispatchers.Unconfined).onTimelineChanged()
        drain(550)
        assertEquals("new", store.snapshot!!.items.single().title)
        first.flushOnStop()
        assertEquals("new", store.snapshot!!.items.single().title)
        fresh.cancel()
    }

    @Test fun partialPlaybackPreservesHiddenItemsAndRestoresOnlySameOwner() {
        for (scenario in listOf("same", "other", "logout", "manual")) {
            val store = FakeQueueStore()
            val local = PersistedQueueItem("local/test", "Local", "A", 60000L)
            val vk = PersistedQueueItem("vk/-1_1", "V", "B", 90000L)
            val all = listOf(vk, local, vk, local, vk)
            store.snapshot = QueueSnapshot(all, 1, 2000, null, vkA.key, shuffleEnabled = true, originalItems = all)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val player = FakePlayerPort()
            val ctl = QueueStateController(store, player, scope, Dispatchers.Unconfined)
            ctl.onSessionsUpdated(emptyMap(), true)
            player.manualPlay()
            ctl.onPlayingChanged(true)
            player.index = 1
            player.positionMs = 23000
            ctl.onPositionSeek()
            ctl.flushOnStop()
            assertEquals(all, store.snapshot!!.items)
            assertEquals(3, store.snapshot!!.currentIndex)
            assertEquals(23000L, store.snapshot!!.positionMs)
            when (scenario) {
                "other" -> ctl.onSessionsUpdated(mapOf(Source.VK to vkB), true)
                "logout" -> ctl.onServiceDisconnected(Source.VK)
                "manual" -> {
                    ctl.beforeQueueReplacement()
                    player.content = QueueContent.Persistable(listOf(local))
                    player.index = 0
                    ctl.onTimelineChanged()
                }
            }
            ctl.onSessionsUpdated(bothA, true)
            ctl.flushOnStop()
            val expected = when (scenario) {
                "same" -> all
                "manual" -> listOf(local)
                else -> listOf(local, local)
            }
            assertEquals(scenario, expected, store.snapshot!!.items)
            assertEquals(scenario, expected, (player.content as QueueContent.Persistable).items)
            assertEquals(expected.indexOfLast { it == local }, player.index)
            assertTrue(player.playing)
            assertEquals(23000L, player.positionMs)
            if (scenario != "manual") assertEquals(expected, ctl.originalItemsForUnshuffle)
            scope.cancel()
        }
    }

    @Test fun repeatedLibraryShuffleUsesNewOriginalEvenForSameVisibleOrder() {
        val store = FakeQueueStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, Dispatchers.Unconfined)
        ctl.onSessionsUpdated(bothA, true)
        val a = PersistedQueueItem("yandex/1", "A", "A", 60000)
        val b = PersistedQueueItem("vk/-1_1", "B", "B", 60000)
        val c = PersistedQueueItem("local/test-c", "C", "C", 60000)
        val live = listOf(c, a, b)
        player.content = QueueContent.Persistable(live)
        player.index = 0
        for (original in listOf(listOf(a,b,c),listOf(b,c,a))) {
            ctl.beforeQueueReplacement(original)
            ctl.onTimelineChanged()
            val snap = requireNotNull(store.snapshot)
            assertTrue(snap.shuffleEnabled)
            assertEquals(original,snap.originalItems)
            assertEquals(live,snap.items)
            assertEquals(0,snap.currentIndex)
        }
        val fresh = FakePlayerPort()
        val restored = QueueStateController(store, fresh, scope, Dispatchers.Unconfined)
        restored.onSessionsUpdated(bothA, true)
        assertTrue(restored.isShuffleEnabled)
        assertEquals(live, (fresh.content as QueueContent.Persistable).items)
        assertEquals(listOf(b,c,a),restored.originalItemsForUnshuffle)
        restored.beforeQueueReplacement()
        restored.onTimelineChanged()
        assertFalse(store.snapshot!!.shuffleEnabled)
        assertTrue(store.snapshot!!.originalItems.isEmpty())
        scope.cancel()
    }

    @Test fun shuffleOfPartialQueuePreservesHiddenSlotsAndUnshuffleOrder() {
        val store = FakeQueueStore()
        val a = PersistedQueueItem("local/test-a", "A", "A", 60000)
        val b = PersistedQueueItem("local/test-b", "B", "A", 60000)
        val vk = PersistedQueueItem("vk/-1_1", "V", "B", 90000)
        val all = listOf(a, vk, b)
        store.snapshot = QueueSnapshot(all, 2, 2000, null, vkA.key)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, Dispatchers.Unconfined)
        ctl.onSessionsUpdated(emptyMap(), true)
        ctl.beginShuffleMutation(true, listOf(a, b))
        player.content = QueueContent.Persistable(listOf(b, a))
        player.index = 0
        ctl.endShuffleMutationAndPersist()
        assertEquals(listOf(b, vk, a), store.snapshot!!.items)
        assertEquals(all, store.snapshot!!.originalItems)
        ctl.onSessionsUpdated(bothA, true)
        assertEquals(all, ctl.originalItemsForUnshuffle)
        assertEquals(listOf(b, vk, a), (player.content as QueueContent.Persistable).items)
        scope.cancel()
    }

    @Test fun explicitNewQueueCanMatchVisibleSubsetWithoutRevivingHiddenItems() {
        val store = FakeQueueStore()
        val local = PersistedQueueItem("local/test", "A", "A", 60000)
        val vk = PersistedQueueItem("vk/-1_1", "V", "B", 90000)
        store.snapshot = QueueSnapshot(listOf(local, vk), 0, 0, null, vkA.key)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, Dispatchers.Unconfined)
        ctl.onSessionsUpdated(emptyMap(), true)
        ctl.beforeQueueReplacement() // explicit startPlaylist command
        player.content = QueueContent.Persistable(listOf(local))
        ctl.onTimelineChanged()
        ctl.onSessionsUpdated(bothA, true)
        assertEquals(listOf(local), store.snapshot!!.items)
        assertEquals(listOf(local), (player.content as QueueContent.Persistable).items)
        scope.cancel()
    }

    private fun mixed3000(): List<PersistedQueueItem> {
        val y = List(1500) { i -> Track(Source.YANDEX, "${10000 + i}", "Яндекс трек ${i + 1}", "Исполнитель Я", 180_000L + i) }
        val v = List(1500) { i -> Track(Source.VK, "-900_${i + 1}", "VK трек ${i + 1}", "Исполнитель VK", 210_000L + i) }
        return weave(y, v).map { t ->
            val src = t.streamSource()
            PersistedQueueItem(src.key, src.title, src.artist, src.durationMs)
        }
    }

    private suspend fun drain(ms: Long = 80L) = delay(ms)

    @Test fun restores3000MixedTracksAt487thTrackAnd1m43sPausedAndResumesOnManualPlay() = runBlocking {
        val store = FakeQueueStore()
        val items = mixed3000()
        assertEquals(3000, items.size)

        // Session 1: play 3000 mixed tracks, move to 487th track (index 486), 1:43 (103_000 ms), pause.
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player1 = FakePlayerPort()
        val ctl1 = QueueStateController(store, player1, scope1, ioDispatcher = Dispatchers.Unconfined, positionIntervalMs = 5_000L)
        ctl1.onSessionsUpdated(bothA, initialized = true)
        drain()

        player1.content = QueueContent.Persistable(items)
        player1.index = 486
        player1.positionMs = 0L
        player1.playing = true
        ctl1.onTimelineChanged()
        ctl1.onPlayingChanged(true)
        drain()
        assertEquals(1, store.replaceCalls)

        player1.positionMs = 103_000L
        player1.playing = false
        ctl1.onPlayingChanged(false)
        drain()
        assertEquals(1, store.replaceCalls)
        assertEquals(1, store.positionUpdates)
        assertEquals(486, store.snapshot!!.currentIndex)
        assertEquals(103_000L, store.snapshot!!.positionMs)
        scope1.cancel()

        // Session 2: cold restart after phone reboot.
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player2 = FakePlayerPort()
        val ctl2 = QueueStateController(store, player2, scope2, ioDispatcher = Dispatchers.Unconfined, positionIntervalMs = 5_000L)

        // Before Sources finishes initializing: empty player must NOT clear snapshot.
        ctl2.onTimelineChanged()
        ctl2.onSessionsUpdated(emptyMap(), initialized = false)
        drain()
        assertEquals(QueueContent.Empty, player2.content)
        assertEquals(0, store.clearCalls)
        assertNotNull(store.snapshot)

        // Sessions restored with matching verified owners.
        ctl2.onSessionsUpdated(bothA, initialized = true)
        drain()
        assertEquals(1, player2.restoreCalls)
        assertFalse(player2.playing)
        assertEquals(0, player2.streamLoads)
        assertEquals(486, player2.index)
        assertEquals(103_000L, player2.positionMs)
        val restored = (player2.content as QueueContent.Persistable).items
        assertEquals(items, restored)
        assertEquals(items[486].key, restored[486].key)
        assertEquals(items[486].durationMs, restored[486].durationMs)
        // Restoring must NOT rewrite all 3000 rows back to storage.
        assertEquals(1, store.replaceCalls)

        // Manual Play starts only the current track from 1:43.
        player2.manualPlay()
        ctl2.onPlayingChanged(true)
        assertTrue(player2.playing)
        assertEquals(1, player2.streamLoads)
        assertEquals(486, player2.index)
        assertEquals(103_000L, player2.positionMs)
        scope2.cancel()
    }

    @Test fun doesNotReplaceActiveQueueWhenSessionsArrive() = runBlocking {
        val store = FakeQueueStore()
        val oldItems = mixed3000().take(10)
        val activeItems = mixed3000().drop(20).take(5)
        store.snapshot = QueueSnapshot(oldItems, 3, 45_000L, yandexA.key, vkA.key)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort().apply {
            content = QueueContent.Persistable(activeItems)
            index = 2
            positionMs = 12_000L
        }
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined)
        ctl.onSessionsUpdated(bothA, initialized = true)
        drain()

        assertEquals(0, player.restoreCalls)
        assertEquals(activeItems, (player.content as QueueContent.Persistable).items)
        assertEquals(2, player.index)
        scope.cancel()
    }

    @Test fun manualSelectionWinsOverLateDatabaseLoad() = runBlocking {
        val store = FakeQueueStore()
        val oldItems = mixed3000().take(20)
        val manualItems = mixed3000().drop(500).take(4)
        store.snapshot = QueueSnapshot(oldItems, 9, 55_000L, yandexA.key, vkA.key)
        val gate = CompletableDeferred<Unit>()
        store.readGate = gate

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.IO)

        ctl.onSessionsUpdated(bothA, initialized = true)
        drain(40)
        // User picks a track manually before DB read completes.
        player.content = QueueContent.Persistable(manualItems)
        player.index = 1
        player.positionMs = 0L
        ctl.onTimelineChanged()

        // Release late DB read.
        gate.complete(Unit)
        drain(100)

        assertEquals(0, player.restoreCalls)
        assertEquals(manualItems, (player.content as QueueContent.Persistable).items)
        assertEquals(manualItems, store.snapshot!!.items)
        assertEquals(1, store.snapshot!!.currentIndex)
        scope.cancel()
    }

    @Test fun filterOrSearchChangeDoesNotRebuildSavedQueueOrder() = runBlocking {
        val store = FakeQueueStore()
        // Custom non-woven order (e.g. from an earlier search or filter).
        val customOrder = listOf(
            PersistedQueueItem("vk/-77_9", "Ночной город", "Артист 1", 190_000L),
            PersistedQueueItem("yandex/42", "Ночной поезд", "Артист 2", 205_000L),
            PersistedQueueItem("vk/-77_3", "Ночной ветер", "Артист 3", 175_000L)
        )
        store.snapshot = QueueSnapshot(customOrder, 1, 61_000L, yandexA.key, vkA.key)

        // Independent catalogue filtering must not affect restored order.
        val catalogue = listOf(
            Track(Source.YANDEX, "42", "Ночной поезд", "Артист 2", 205_000L),
            Track(Source.YANDEX, "99", "Утро", "Артист 4", 150_000L),
            Track(Source.VK, "-77_3", "Ночной ветер", "Артист 3", 175_000L)
        )
        assertEquals(1, catalogue.matching(Source.YANDEX, "утро").size)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined)
        ctl.onSessionsUpdated(bothA, initialized = true)
        drain()

        assertEquals(customOrder, (player.content as QueueContent.Persistable).items)
        assertEquals(1, player.index)
        assertEquals(61_000L, player.positionMs)
        scope.cancel()
    }

    @Test fun coldStartWaitsForDownloadsBeforeRestoringAnOwnerlessQueue() = runBlocking {
        val store = FakeQueueStore()
        val items = mixed3000().take(6) + PersistedQueueItem("local/test", "Local", "A", 60000L)
        store.snapshot = QueueSnapshot(items, 5, 77000L, null, null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val available = mutableSetOf<String>()
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined,
            isOfflineAvailable = available::contains)
        ctl.onSessionsUpdated(emptyMap(), initialized = false)
        drain()
        assertEquals(0, player.restoreCalls)
        assertEquals(items, store.snapshot!!.items)
        available.addAll(items.drop(1).dropLast(1).map { it.key })
        ctl.onSessionsUpdated(emptyMap(), initialized = true)
        drain()
        assertEquals(items.drop(1), (player.content as QueueContent.Persistable).items)
        assertEquals(4, player.index)
        assertEquals(77000L, player.positionMs)
        assertEquals(0, store.clearCalls)
        scope.cancel()
    }

    @Test fun offlineColdStartLeavesPlayerEmptyWithoutErasingSnapshotThenRestoresOnReconnect() = runBlocking {
        val store = FakeQueueStore()
        val items = mixed3000().take(12)
        store.snapshot = QueueSnapshot(items, 5, 77_000L, yandexA.key, vkA.key)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined)

        // Cold boot with no internet: Sources finishes initialized=true with no verified owners.
        ctl.onSessionsUpdated(emptyMap(), initialized = true)
        drain()
        assertEquals(QueueContent.Empty, player.content)
        assertEquals(0, store.clearCalls)
        assertNotNull(store.snapshot)

        // Network returns and the same accounts confirm while player is still empty.
        ctl.onSessionsUpdated(bothA, initialized = true)
        drain()
        assertEquals(1, player.restoreCalls)
        assertEquals(items, (player.content as QueueContent.Persistable).items)
        assertEquals(5, player.index)
        assertEquals(77_000L, player.positionMs)
        scope.cancel()
    }

    @Test fun logoutPrunesDisconnectedServiceAndDoesNotReturnAfterRestart() = runBlocking {
        val store = FakeQueueStore()
        val items = listOf(
            PersistedQueueItem("yandex/1", "Я1", "A", 180_000L),
            PersistedQueueItem("vk/-1_1", "V1", "B", 190_000L),
            PersistedQueueItem("yandex/2", "Я2", "A", 200_000L),
            PersistedQueueItem("vk/-1_2", "V2", "B", 210_000L)
        )
        store.snapshot = QueueSnapshot(items, 2, 44_000L, yandexA.key, vkA.key)

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player1 = FakePlayerPort()
        val ctl1 = QueueStateController(store, player1, scope1, ioDispatcher = Dispatchers.Unconfined)
        ctl1.onServiceDisconnected(Source.VK)
        drain()
        scope1.cancel()

        assertEquals(listOf("yandex/1", "yandex/2"), store.snapshot!!.items.map { it.key })
        assertNull(store.snapshot!!.vkOwner)
        // Track at old index 2 ("yandex/2") shifted to index 1, keeping its 44_000 ms position.
        assertEquals(1, store.snapshot!!.currentIndex)
        assertEquals(44_000L, store.snapshot!!.positionMs)

        // Restart with both accounts connected again: logged-out VK tracks must NOT come back.
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player2 = FakePlayerPort()
        val ctl2 = QueueStateController(store, player2, scope2, ioDispatcher = Dispatchers.Unconfined)
        ctl2.onSessionsUpdated(bothA, initialized = true)
        drain()
        assertEquals(listOf("yandex/1", "yandex/2"), (player2.content as QueueContent.Persistable).items.map { it.key })
        assertEquals(1, player2.index)
        assertEquals(44_000L, player2.positionMs)
        scope2.cancel()
    }

    @Test fun accountSwitchNeverRestoresPreviousOwnersTracks() = runBlocking {
        val store = FakeQueueStore()
        val items = listOf(
            PersistedQueueItem("yandex/1", "Я1", "A", 180_000L),
            PersistedQueueItem("vk/-1_1", "V1", "B", 190_000L),
            PersistedQueueItem("yandex/2", "Я2", "A", 200_000L)
        )
        // Current track is VK (index 1, position 50s) belonging to vkA.
        store.snapshot = QueueSnapshot(items, 1, 50_000L, yandexA.key, vkA.key)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined)

        // VK switched from vkA to vkB while Yandex is still yandexA.
        ctl.onSessionsUpdated(mapOf(Source.YANDEX to yandexA, Source.VK to vkB), initialized = true)
        drain()

        val restored = (player.content as QueueContent.Persistable).items
        assertEquals(listOf("yandex/1", "yandex/2"), restored.map { it.key })
        // Current VK track was removed -> index points to next surviving Yandex track at 0 ms.
        assertEquals(1, player.index)
        assertEquals(0L, player.positionMs)
        assertNull(store.snapshot!!.vkOwner)
        assertEquals(listOf("yandex/1", "yandex/2"), store.snapshot!!.items.map { it.key })
        scope.cancel()
    }

    @Test fun nonPersistableQueueNeverSavesAndCancelsPendingRestore() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            PersistedQueueItem("preview/75049876", "Капли", "Дора", 30_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PersistedQueueItem("sample/0", "Проба", "Дуэт", 12_000L)
        }

        val store = FakeQueueStore()
        val saved = mixed3000().take(4)
        store.snapshot = QueueSnapshot(saved, 2, 33_000L, yandexA.key, vkA.key)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = FakePlayerPort().apply { content = QueueContent.NonPersistable }
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined)

        ctl.onTimelineChanged()
        ctl.onSessionsUpdated(bothA, initialized = true)
        drain()

        assertEquals(0, player.restoreCalls)
        assertEquals(0, store.replaceCalls)
        assertEquals(0, store.positionUpdates)
        assertEquals(saved, store.snapshot!!.items)
        scope.cancel()
    }

    @Test fun periodicSavingAndAutoSkipTransitionUpdatePositionWithoutRewritingList() = runBlocking {
        val store = FakeQueueStore()
        val items = mixed3000()

        // Player events and timer callbacks share one application thread, just as on Android.
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val player = FakePlayerPort()
        val ctl = QueueStateController(store, player, scope, ioDispatcher = Dispatchers.Unconfined, positionIntervalMs = 30L)
        ctl.onSessionsUpdated(bothA, initialized = true)
        drain(30)

        player.content = QueueContent.Persistable(items)
        player.index = 4
        player.positionMs = 10_000L
        player.playing = true
        ctl.onTimelineChanged()
        ctl.onPlayingChanged(true)
        drain(20)
        assertEquals(1, store.replaceCalls)

        val initialScans = player.scans
        ctl.flushOnStop() // activity removed while the service keeps playing
        // Periodic save ticks while playing without onDestroy.
        player.positionMs = 15_500L
        kotlinx.coroutines.withTimeout(2_000L) {
            while (store.positionUpdates == 0) delay(5L)
        }
        assertEquals(1, store.replaceCalls)
        assertTrue(store.positionUpdates >= 1)
        assertEquals(15_500L, store.snapshot!!.positionMs)

        // Simulated PlaybackRecovery auto-skip to next track (index 5, position 0), then pause on 3rd failure / offline.
        player.index = 5
        player.positionMs = 0L
        ctl.onMediaItemTransition()
        player.playing = false
        ctl.onPlayingChanged(false)
        drain(40)

        assertEquals(1, store.replaceCalls)
        assertEquals(5, store.snapshot!!.currentIndex)
        assertEquals(0L, store.snapshot!!.positionMs)
        assertEquals(3000, store.snapshot!!.items.size)
        assertEquals(initialScans, player.scans)
        scope.cancel()
    }

    @Test fun failedWritesNeverAdvanceCheckpointOrPatchAnOlderList() {
        val data = FakeQueueStore()
        val snapshot = QueueSnapshot(mixed3000(), 0, 0, yandexA.key, vkA.key)
        val store = object : QueueStore by data {
            var broken = true
            override fun replace(snapshot: QueueSnapshot) {
                check(!broken)
                data.replace(snapshot)
            }
            override fun updatePosition(currentIndex: Int, positionMs: Long, updatedAtMs: Long) {
                check(!broken)
                data.updatePosition(currentIndex, positionMs, updatedAtMs)
            }
        }
        val writer = QueueCheckpoint(snapshot, saved = false)
        assertThrows(IllegalStateException::class.java) { writer.write(store, snapshot, true) }
        assertNull(data.snapshot)
        store.broken = false
        writer.write(store, snapshot.copy(currentIndex = 486), true)
        assertEquals(486, data.snapshot!!.currentIndex)
        assertEquals(1, data.replaceCalls)
        assertEquals(0, data.positionUpdates)
        val moved = snapshot.copy(currentIndex = 486, positionMs = 103000)
        store.broken = true
        assertThrows(IllegalStateException::class.java) { writer.write(store, moved, true) }
        store.broken = false
        writer.write(store, moved, true)
        writer.write(store, moved, true)
        assertEquals(103000, data.snapshot!!.positionMs)
        assertEquals(1, data.positionUpdates)
    }

    @Test fun exportedSchemasKeepV1AndDefineV2QueueTables() {
        val dir = listOf(
            File("schemas/app.duet.mobile.database.LibraryDatabase"),
            File("app/schemas/app.duet.mobile.database.LibraryDatabase")
        ).first { it.isDirectory }
        val v1 = File(dir, "1.json").readText()
        val v2 = File(dir, "2.json").readText()

        assertTrue(v1.contains("\"version\": 1"))
        assertTrue(v1.contains("3473cfcd6fef7509a2d611a07364b160"))
        assertTrue(v2.contains("\"version\": 2"))
        assertTrue(v2.contains("\"tableName\": \"libraries\""))
        assertTrue(v2.contains("\"tableName\": \"liked_tracks\""))
        assertTrue(v2.contains("\"tableName\": \"queue_state\""))
        assertTrue(v2.contains("\"tableName\": \"queue_items\""))
        assertTrue(v2.contains("CREATE UNIQUE INDEX IF NOT EXISTS `index_queue_items_queueId_position` ON `\${TABLE_NAME}` (`queueId`, `position`)"))
    }
}
