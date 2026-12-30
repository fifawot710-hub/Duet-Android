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
    // Keep the current occurrence, position and play/pause state on reconnect.
    fun reconcile(items: List<PersistedQueueItem>, current: Int)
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
            // With no verified owner only individual downloaded items may survive.
            // One missing file must not discard all the other downloads from this service.
            savedOwner == null -> Unit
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

    // A previous service may still be draining writes. Reads and retries share the same
    // FIFO lock; callbacks arriving after a newer service accessed storage are obsolete.
    private companion object {
        val ioMutex = Mutex()
        val generations = java.util.concurrent.atomic.AtomicLong()
        var latestAccess = 0L // guarded by ioMutex
    }
    private val generation = generations.incrementAndGet()
    private fun acceptAccess(): Boolean {
        if (generation < latestAccess) return false
        latestAccess = generation
        return true
    }

    private var visibleIndices: IntArray? = null
    private val disconnected = mutableSetOf<Source>()
    private var restoreState = RestoreState.PENDING
    private var restoringNow = false
    private var mutatingShuffle = false
    private var replacingQueue = false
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
        val indices = visibleIndices
        val full = checkpoint?.base
        if (indices != null && full != null && content.items.size == indices.size) {
            // Shuffle only the visible slots. A temporarily hidden source retains its
            // place, owner and pre-shuffle order until it is available again.
            val order = full.items.toMutableList()
            indices.forEachIndexed { live, stored -> order[stored] = content.items[live] }
            val index = player.currentIndex().coerceIn(content.items.indices)
            val snapshot = full.copy(
                items = order, currentIndex = indices[index], positionMs = player.currentPositionMs().coerceAtLeast(0L),
                repeatMode = player.repeatMode(), updatedAtMs = nowMs(), shuffleEnabled = shuffleEnabled,
                originalItems = if (shuffleEnabled) full.items else emptyList()
            )
            trackedKeys = content.items.map { it.identity }
            val next = QueueCheckpoint(snapshot, saved = false)
            checkpoint = next
            enqueueIo { next.write(store, snapshot, force = true) }
            return
        }
        persistFullQueue(content.items)
    }

    // An explicit replacement is not a position update, even if all visible keys match.
    fun beforeQueueReplacement(originalOrder: List<PersistedQueueItem> = emptyList()) {
        replacingQueue = true
        val wasEnabled = shuffleEnabled
        // Always replace the baseline, even on a second shuffle of the same library.
        originalBeforeShuffle = originalOrder
        shuffleEnabled = originalOrder.size > 1
        if (wasEnabled != shuffleEnabled) onShuffleChanged(shuffleEnabled)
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

        val saved = checkpoint?.base
        val changed = owners.keys.filterTo(mutableSetOf()) { source ->
            val owner = saved?.ownerFor(source)
            owner != null && owner != owners[source]?.key
        }
        if (visibleIndices != null || changed.isNotEmpty()) reconcilePartial(changed)
        // If the player already has an active queue, never replace it with an old snapshot.
        if (restoreState == RestoreState.PENDING) {
            if (userModified || player.readContent() !is QueueContent.Empty) {
                restoreState = RestoreState.CANCELLED
                return
            }
            restoreState = RestoreState.LOADING
            scope.launch {
                val snapshot = ioMutex.withLock {
                    if (!acceptAccess()) return@launch
                    withContext(ioDispatcher) { runCatching { store.read() }.getOrElse { onStorageFailure(); null } }
                }
                applyRestored(snapshot)
            }
        }
    }

    fun onServiceDisconnected(service: Source) {
        verifiedOwners = verifiedOwners - service
        if (restoreState == RestoreState.LOADING || restoreState == RestoreState.PENDING) disconnected += service
        if (checkpoint?.base?.items?.any { it.service == service } == true &&
            reconcilePartial(setOf(service))) return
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
        val replacing = replacingQueue
        replacingQueue = false
        when (val content = player.readContent()) {
            QueueContent.Empty -> {
                stopTicker()
                // Never wipe a saved snapshot because the player starts empty before restoration.
                if (restoreState == RestoreState.PENDING || restoreState == RestoreState.LOADING) return
                if (trackedKeys != null) {
                    trackedKeys = null
                    visibleIndices = null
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
                visibleIndices = null
                checkpoint = null
            }
            is QueueContent.Persistable -> {
                userModified = true
                if (restoreState == RestoreState.PENDING || restoreState == RestoreState.LOADING) {
                    restoreState = RestoreState.CANCELLED
                }
                val keys = content.items.map { it.identity }
                if (!replacing && keys == trackedKeys && checkpoint != null) {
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

        val candidate = pruneSnapshotServices(snapshot, disconnected) ?: run {
            restoreState = RestoreState.DONE
            return
        }
        val result = filterSnapshotForOwners(candidate, verifiedOwners, isOfflineAvailable)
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
        trackedKeys = restored.items.map { it.identity }
        shuffleEnabled = restored.shuffleEnabled
        originalBeforeShuffle = if (restored.shuffleEnabled) restored.originalItems else emptyList()
        onShuffleChanged(shuffleEnabled)
        val full = requireNotNull(pruneSnapshotServices(candidate, result.mismatchedServices))
        bindSnapshot(full, restored, saved = result.mismatchedServices.isEmpty())
    }

    // The full order stays on disk. Map each visible occurrence (including duplicates)
    // to its actual index, once per change, never during the position ticker.
    private fun bindSnapshot(full: QueueSnapshot, visible: QueueSnapshot, saved: Boolean) {
        visibleIndices = if (full.items.size == visible.items.size) null else {
            var next = 0
            IntArray(visible.items.size) { i ->
                while (full.items[next] != visible.items[i]) next++
                next++
            }
        }
        checkpoint = QueueCheckpoint(full, saved)
    }

    private fun reconcilePartial(removed: Set<Source>): Boolean {
        val writer = checkpoint ?: return false
        val content = player.readContent() as? QueueContent.Persistable ?: return false
        if (content.items.map { it.identity } != trackedKeys) return false
        val live = player.currentIndex()
        if (live !in content.items.indices) return false
        val index = visibleIndices?.get(live) ?: live
        val current = writer.base.copy(currentIndex = index, positionMs = player.currentPositionMs(),
            repeatMode = player.repeatMode(), updatedAtMs = nowMs())
        val filtered = filterSnapshotForOwners(current, verifiedOwners - removed, isOfflineAvailable)
        val revoked = removed + filtered.mismatchedServices
        val full = pruneSnapshotServices(current, revoked)
        val visible = full?.let { filterSnapshotForOwners(it, verifiedOwners, isOfflineAvailable).snapshot }
        if (full == null || visible == null) {
            visibleIndices = null
            checkpoint = null
            trackedKeys = null
            resetShuffle()
            restoringNow = true
            try { player.reconcile(emptyList(), 0) } finally { restoringNow = false }
            enqueueIo { if (full == null) store.clear() else store.replace(full) }
            restoreState = if (full == null) RestoreState.DONE else RestoreState.PENDING
            userModified = false
            return true
        }
        val keys = visible.items.map { it.identity }
        if (keys == trackedKeys && revoked.isEmpty()) return true
        if (keys != trackedKeys) {
            restoringNow = true
            try { player.reconcile(visible.items, visible.currentIndex) } finally { restoringNow = false }
            trackedKeys = keys
        }
        originalBeforeShuffle = visible.originalItems
        shuffleEnabled = visible.shuffleEnabled
        onShuffleChanged(shuffleEnabled)
        bindSnapshot(full, visible, saved = false)
        val next = requireNotNull(checkpoint)
        enqueueIo { next.write(store, full, force = true) }
        return true
    }

    private fun persistFullQueue(items: List<PersistedQueueItem>) {
        visibleIndices = null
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
        trackedKeys = items.map { it.identity }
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
        val live = player.currentIndex()
        val index = visibleIndices?.let { it.getOrNull(live) ?: return } ?: live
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
                if (!acceptAccess()) return@withLock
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
            store.updatePlayback(next)
            confirmed = next
            return
        }
        if (next.currentIndex == old.currentIndex &&
            abs(next.positionMs - old.positionMs) < (if (force) 1L else 1000L)) return
        store.updatePosition(next.currentIndex, next.positionMs, next.updatedAtMs)
        confirmed = next
    }
}
