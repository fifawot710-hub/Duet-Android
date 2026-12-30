package app.duet.mobile.database

import app.duet.mobile.core.Source
import app.duet.mobile.queue.AudioFormat
import app.duet.mobile.queue.QueueSource
import app.duet.mobile.queue.itemService

/**
 * One persisted queue entry. Only stable Yandex/VK stream keys and display metadata
 * are allowed here — never temporary stream URLs, tokens, cookies, previews or local files.
 */
internal data class PersistedQueueItem(
    val key: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val coverUrl: String? = null,
    val occurrence: Long? = null
) {
    init {
        require(itemService(key) != null) { "Unsupported queue item key: $key" }
    }

    val identity get() = "$key:$occurrence"
    val service: Source get() = requireNotNull(itemService(key))

    fun toQueueSource(): QueueSource = QueueSource(
        key = key,
        title = title,
        artist = artist,
        format = if (service == Source.YANDEX) AudioFormat.MP3 else AudioFormat.AUTO,
        durationMs = durationMs.coerceAtLeast(0L),
        coverUrl = coverUrl,
        occurrence = occurrence
    )
}

/**
 * Atomic snapshot of the player's queue, exact order, playback position, repeat/shuffle
 * state, pre-shuffle order (when shuffled), and verified owners.
 */
internal data class QueueSnapshot(
    val items: List<PersistedQueueItem>,
    val currentIndex: Int,
    val positionMs: Long,
    val yandexOwner: String?,
    val vkOwner: String?,
    val updatedAtMs: Long = 0L,
    val repeatMode: Int = 0,
    val shuffleEnabled: Boolean = false,
    val originalItems: List<PersistedQueueItem> = emptyList()
) {
    init {
        require(items.isNotEmpty())
        require(currentIndex in items.indices)
        require(positionMs >= 0L)
    }

    fun ownerFor(service: Source): String? = when (service) {
        Source.YANDEX -> yandexOwner
        Source.VK -> vkOwner
        Source.LOCAL -> null
    }
}

internal interface QueueStore {
    fun read(): QueueSnapshot?
    fun replace(snapshot: QueueSnapshot)
    fun updatePosition(currentIndex: Int, positionMs: Long, updatedAtMs: Long)
    fun updateModes(repeatMode: Int, shuffleEnabled: Boolean, updatedAtMs: Long) {}
    fun updatePlayback(snapshot: QueueSnapshot) = replace(snapshot)
    fun clear()
}
