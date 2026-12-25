package app.duet.mobile.queue

import app.duet.mobile.core.Source
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.database.PersistedQueueItem
import app.duet.mobile.database.QueueSnapshot
import app.duet.mobile.database.QueueStore
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed class QueueContent {
    data object Empty : QueueContent()
    data object NonPersistable : QueueContent()
    data class Persistable(val items: List<PersistedQueueItem>) : QueueContent()
}

internal interface QueuePlayerPort {
    fun readContent(): QueueContent
    fun currentIndex(): Int
    fun currentPositionMs(): Long
    fun isPlaying(): Boolean
    fun repeatMode(): Int = 0
    fun restorePaused(
        items: List<PersistedQueueItem>,
        startIndex: Int,
        positionMs: Long,
        repeatMode: Int = 0
    )
}

internal data class FilteredSnapshot(
    val snapshot: QueueSnapshot?,
    val mismatchedServices: Set<Source>,
    val waitingServices: Set<Source>
)

/**
 * Keep only items whose service is currently connected with the exact same verified owner.
 * Tracks which services had a different confirmed account (`mismatchedServices`) vs simply
 * did not connect yet (`waitingServices`), so offline boots do not erase saved snapshots.
 */
internal fun filterSnapshotForOwners(
    snapshot: QueueSnapshot,
    verifiedOwners: Map<Source, LibraryOwner>,
    isOfflineAvailable: (String) -> Boolean = { false }
): FilteredSnapshot {
    val allowed = mutableSetOf<Source>()
    val mismatched = mutableSetOf<Source>()
    val waiting = mutableSetOf<Source>()

    for (service in Source.ONLINE_SERVICES) {
        val hasItems = snapshot.items.any { it.service == service }
        if (!hasItems) continue
        val savedOwner = snapshot.ownerFor(service)
        val liveOwner = verifiedOwners[service]
        when {
            savedOwner == null -> {
                // Offline-only downloaded items may have been persisted without a verified online owner.
                val hasUnbackedOnline = snapshot.items.any { it.service == service && !isOfflineAvailable(it.key) }
                if (hasUnbackedOnline) mismatched += service
            }
            liveOwner == null -> waiting += service
            liveOwner.key == savedOwner -> allowed += service
            else -> mismatched += service
        }
    }

    fun canKeep(item: PersistedQueueItem): Boolean = when (item.service) {
        Source.LOCAL -> true
        else -> item.service in allowed || (item.service !in mismatched && isOfflineAvailable(item.key))
    }

    val remaining = ArrayList<PersistedQueueItem>(snapshot.items.size)
    var newIndex = 0
    var lostCurrent = false
    for (i in snapshot.items.indices) {
        val item = snapshot.items[i]
        if (canKeep(item)) {
            if (i < snapshot.currentIndex) newIndex++
            remaining.add(item)
        } else if (i == snapshot.currentIndex) {
            lostCurrent = true
        }
    }

    val filteredOriginal = if (snapshot.shuffleEnabled) {
        snapshot.originalItems.filter(::canKeep)
    } else emptyList()

    val filtered = if (remaining.isEmpty()) null else QueueSnapshot(
        items = remaining,
        currentIndex = newIndex.coerceAtMost(remaining.lastIndex),
        positionMs = if (lostCurrent) 0L else snapshot.positionMs.coerceAtLeast(0L),
        yandexOwner = if (Source.YANDEX in allowed || remaining.any { it.service == Source.YANDEX }) snapshot.yandexOwner else null,
        vkOwner = if (Source.VK in allowed || remaining.any { it.service == Source.VK }) snapshot.vkOwner else null,
        updatedAtMs = snapshot.updatedAtMs,
        repeatMode = snapshot.repeatMode,
        shuffleEnabled = snapshot.shuffleEnabled && filteredOriginal.isNotEmpty(),
        originalItems = filteredOriginal
    )
    return FilteredSnapshot(filtered, mismatched, waiting)
}

internal fun pruneSnapshotServices(snapshot: QueueSnapshot, removed: Set<Source>): QueueSnapshot? {
    if (removed.isEmpty()) return snapshot
    val remaining = ArrayList<PersistedQueueItem>(snapshot.items.size)
    var newIndex = 0
    var lostCurrent = false
    for (i in snapshot.items.indices) {
        val item = snapshot.items[i]
        if (item.service !in removed) {
            if (i < snapshot.currentIndex) newIndex++
            remaining.add(item)
        } else if (i == snapshot.currentIndex) {
            lostCurrent = true
        }
    }
    if (remaining.isEmpty()) return null
    val hasYandex = remaining.any { it.service == Source.YANDEX }
    val hasVk = remaining.any { it.service == Source.VK }
    val prunedOriginal = if (snapshot.shuffleEnabled) {
        snapshot.originalItems.filter { it.service !in removed }
    } else emptyList()
    return QueueSnapshot(
        items = remaining,
        currentIndex = newIndex.coerceAtMost(remaining.lastIndex),
        positionMs = if (lostCurrent) 0L else snapshot.positionMs.coerceAtLeast(0L),
        yandexOwner = if (hasYandex) snapshot.yandexOwner else null,
        vkOwner = if (hasVk) snapshot.vkOwner else null,
        updatedAtMs = snapshot.updatedAtMs,
        repeatMode = snapshot.repeatMode,
        shuffleEnabled = snapshot.shuffleEnabled && prunedOriginal.isNotEmpty(),
        originalItems = prunedOriginal
    )
}

/**
 * Owns queue persistence and cold-start restoration inside PlaybackService.
 * All public methods run on the player's application thread; storage operations run
 * strictly sequentially on `ioDispatcher` so older writes can never overwrite newer ones.
 */
internal class QueueStateController(
    private val store: QueueStore,
    private val player: QueuePlayerPort,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val positionIntervalMs: Long = 30_000L,
    private val onStorageFailure: () -> Unit = {},
    private val onShuffleChanged: (Boolean) -> Unit = {},
    private val isOfflineAvailable: (String) -> Boolean = { false }
) {
    private enum class RestoreState { PENDING, LOADING, DONE, CANCELLED }

    private val ioMutex = Mutex()
    private var restoreState = RestoreState.PENDING
    private var restoringNow = false
    private var mutatingShuffle = false
    private var userModified = false
    private var verifiedOwners: Map<Source, LibraryOwner> = emptyMap()
    private var trackedKeys: List<String>? = null
    // One writer per playlist revision. Only it knows what actually committed on disk.
    private var checkpoint: QueueCheckpoint? = null
    private var shuffleEnabled = false
    private var originalBeforeShuffle: List<PersistedQueueItem> = emptyList()
    private var tickerJob: Job? = null

    val isShuffleEnabled: Boolean get() = shuffleEnabled
    val originalItemsForUnshuffle: List<PersistedQueueItem> get() = originalBeforeShuffle

    fun beginShuffleMutation(enabled: Boolean, originalOrder: List<PersistedQueueItem>) {
        mutatingShuffle = true
        shuffleEnabled = enabled
        originalBeforeShuffle = if (enabled) originalOrder else emptyList()
        onShuffleChanged(enabled)
    }

    fun endShuffleMutationAndPersist() {
        mutatingShuffle = false
        val content = player.readContent() as? QueueContent.Persistable ?: return
        persistFullQueue(content.items)
    }

    fun resetShuffle() {
        if (!shuffleEnabled && originalBeforeShuffle.isEmpty()) return
        shuffleEnabled = false
        originalBeforeShuffle = emptyList()
        onShuffleChanged(false)
    }

    fun onRepeatModeChanged(repeatMode: Int) {
        if (restoringNow) return
        persistPosition(force = true, repeatMode = repeatMode)
    }

    fun onSessionsUpdated(owners: Map<Source, LibraryOwner>, initialized: Boolean) {
        verifiedOwners = owners
        if (!initialized) return

        // If the player already has an active queue, never replace it with an old snapshot.
        if (restoreState == RestoreState.PENDING) {
            if (userModified || player.readContent() !is QueueContent.Empty) {
                restoreState = RestoreState.CANCELLED
                return
            }
            restoreState = RestoreState.LOADING
            scope.launch {
                val snapshot = ioMutex.withLock {
                    withContext(ioDispatcher) { runCatching { store.read() }.getOrNull() }
                }
                applyRestored(snapshot)
            }
        }
    }

    fun onServiceDisconnected(service: Source) {
        verifiedOwners = verifiedOwners - service
        enqueueIo {
            val current = store.read() ?: return@enqueueIo
            val pruned = pruneSnapshotServices(current, setOf(service))
            when {
                pruned == null -> store.clear()
                pruned != current -> store.replace(pruned)
            }
        }
    }

    fun onTimelineChanged() {
        if (restoringNow || mutatingShuffle) return
        when (val content = player.readContent()) {
            QueueContent.Empty -> {
                stopTicker()
                // Never wipe a saved snapshot because the player starts empty before restoration.
                if (restoreState == RestoreState.PENDING || restoreState == RestoreState.LOADING) return
                if (trackedKeys != null) {
                    trackedKeys = null
                    checkpoint = null
                    if (shuffleEnabled) {
                        shuffleEnabled = false
                        originalBeforeShuffle = emptyList()
                        onShuffleChanged(false)
                    }
                    enqueueIo { store.clear() }
                }
            }
            QueueContent.NonPersistable -> {
                userModified = true
                if (restoreState == RestoreState.PENDING || restoreState == RestoreState.LOADING) {
                    restoreState = RestoreState.CANCELLED
                }
                stopTicker()
                trackedKeys = null
                checkpoint = null
            }
            is QueueContent.Persistable -> {
                userModified = true
                if (restoreState == RestoreState.PENDING || restoreState == RestoreState.LOADING) {
                    restoreState = RestoreState.CANCELLED
                }
                val keys = content.items.map { it.key }
                if (keys == trackedKeys && checkpoint != null) {
                    persistPosition(force = false)
                    return
                }
                persistFullQueue(content.items)
            }
        }
    }

    fun onMediaItemTransition() {
        if (restoringNow) return
        persistPosition(force = true)
    }

    fun onPositionSeek() {
        if (restoringNow) return
        persistPosition(force = true)
    }

    fun onPlayingChanged(isPlaying: Boolean) {
        if (restoringNow) return
        if (isPlaying) {
            if (trackedKeys != null && checkpoint == null) {
                val content = player.readContent()
                if (content is QueueContent.Persistable) persistFullQueue(content.items)
            }
            startTicker()
        } else {
            stopTicker()
            persistPosition(force = true)
        }
    }

    // Removing the activity does not necessarily stop background playback.
    fun flushOnStop() {
        if (checkpoint != null) persistPosition(force = true)
    }

    private fun applyRestored(snapshot: QueueSnapshot?) {
        if (userModified || restoreState != RestoreState.LOADING || player.readContent() !is QueueContent.Empty) {
            restoreState = RestoreState.CANCELLED
            return
        }
        if (snapshot == null) {
            restoreState = RestoreState.DONE
            return
        }

        val result = filterSnapshotForOwners(snapshot, verifiedOwners, isOfflineAvailable)
        if (result.mismatchedServices.isNotEmpty()) {
            val servicesToPrune = result.mismatchedServices
            enqueueIo {
                val current = store.read() ?: return@enqueueIo
                val pruned = pruneSnapshotServices(current, servicesToPrune)
                if (pruned == null) store.clear() else store.replace(pruned)
            }
        }

        val restored = result.snapshot
        if (restored == null) {
            // If some services simply did not connect yet (e.g. offline boot), stay PENDING so a
            // later reconnect while the player is still empty can still restore the snapshot.
            restoreState = if (result.waitingServices.isNotEmpty()) RestoreState.PENDING else RestoreState.DONE
            return
        }

        restoringNow = true
        try {
            player.restorePaused(restored.items, restored.currentIndex, restored.positionMs, restored.repeatMode)
        } finally {
            restoringNow = false
        }
        restoreState = RestoreState.DONE
        trackedKeys = restored.items.map { it.key }
        shuffleEnabled = restored.shuffleEnabled
        originalBeforeShuffle = if (restored.shuffleEnabled) restored.originalItems else emptyList()
        onShuffleChanged(shuffleEnabled)
        // Only treat QueueStore as index-aligned with the live player if no waiting service's
        // tracks remain hidden in the stored snapshot.
        checkpoint = if (result.waitingServices.isEmpty()) QueueCheckpoint(restored, saved = true) else null
    }

    private fun persistFullQueue(items: List<PersistedQueueItem>) {
        if (items.isEmpty()) return
        val hasOnlineYandex = items.any { it.service == Source.YANDEX && !isOfflineAvailable(it.key) }
        val hasOnlineVk = items.any { it.service == Source.VK && !isOfflineAvailable(it.key) }
        val hasAnyYandex = items.any { it.service == Source.YANDEX }
        val hasAnyVk = items.any { it.service == Source.VK }
        val yandexOwner = if (hasAnyYandex) verifiedOwners[Source.YANDEX]?.key else null
        val vkOwner = if (hasAnyVk) verifiedOwners[Source.VK]?.key else null
        // Without verified ownership for non-downloaded online items, keep queue memory-only.
        if ((hasOnlineYandex && yandexOwner == null) || (hasOnlineVk && vkOwner == null)) {
            trackedKeys = null
            checkpoint = null
            return
        }
        val index = player.currentIndex().coerceIn(0, items.lastIndex)
        val pos = player.currentPositionMs().coerceAtLeast(0L)
        val repeat = player.repeatMode()
        val snapshot = QueueSnapshot(
            items = items,
            currentIndex = index,
            positionMs = pos,
            yandexOwner = yandexOwner,
            vkOwner = vkOwner,
            updatedAtMs = nowMs(),
            repeatMode = repeat,
            shuffleEnabled = shuffleEnabled,
            originalItems = if (shuffleEnabled) originalBeforeShuffle else emptyList()
        )
        trackedKeys = items.map { it.key }
        val writer = QueueCheckpoint(snapshot, saved = false)
        checkpoint = writer
        enqueueIo { writer.write(store, snapshot, force = true) }
    }

    private fun persistPosition(force: Boolean, repeatMode: Int = player.repeatMode()) {
        if (mutatingShuffle || restoringNow || trackedKeys == null) return
        val writer = checkpoint
        if (writer == null) {
            // A partially restored queue needs its own index space before the first update.
            val content = player.readContent() as? QueueContent.Persistable ?: return
            persistFullQueue(content.items)
            return
        }
        // Playlist changes arrive separately in onTimelineChanged. Share the immutable item list.
        val index = player.currentIndex()
        if (index !in writer.base.items.indices) return
        val next = writer.base.copy(currentIndex = index, positionMs = player.currentPositionMs().coerceAtLeast(0L),
            repeatMode = repeatMode, updatedAtMs = nowMs())
        enqueueIo { writer.write(store, next, force) }
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(positionIntervalMs)
                if (player.isPlaying()) persistPosition(force = false)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun enqueueIo(block: () -> Unit) {
        // Queue before returning; already accepted saves must outlive serviceScope cancellation.
        scope.launch(NonCancellable, start = CoroutineStart.UNDISPATCHED) {
            ioMutex.withLock {
                withContext(ioDispatcher) {
                    try {
                        block()
                    } catch (_: Exception) {
                        onStorageFailure()
                        // Retry in order, never after a newer playlist has replaced this one.
                        delay(250)
                        try { block() } catch (_: Exception) { onStorageFailure() }
                    }
                }
            }
        }
    }
}

/** Access to confirmed is serialized by the controller's IO mutex, never the player thread. */
internal class QueueCheckpoint(val base: QueueSnapshot, saved: Boolean) {
    private var confirmed: QueueSnapshot? = if (saved) base else null

    fun write(store: QueueStore, next: QueueSnapshot, force: Boolean) {
        val old = confirmed
        if (old == null) {
            store.replace(next)
            confirmed = next
            return
        }
        if (old.repeatMode != next.repeatMode) {
            store.updateModes(next.repeatMode, next.shuffleEnabled, next.updatedAtMs)
            confirmed = old.copy(repeatMode = next.repeatMode)
        }
        if (next.currentIndex == old.currentIndex &&
            abs(next.positionMs - old.positionMs) < (if (force) 1L else 1000L)) return
        store.updatePosition(next.currentIndex, next.positionMs, next.updatedAtMs)
        confirmed = next
    }
}
