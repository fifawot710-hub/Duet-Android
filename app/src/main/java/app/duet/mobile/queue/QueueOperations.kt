package app.duet.mobile.queue

import androidx.media3.common.Player
import kotlin.random.Random

/**
 * Fisher-Yates shuffle without repeats: pins the currently playing item at index 0
 * and randomly permutes every remaining item so no track repeats until the full queue ends.
 */
internal fun <T> shuffleQueue(items: List<T>, currentIndex: Int, random: Random = Random.Default): List<T> {
    if (items.size <= 1) return items
    val safeIndex = currentIndex.coerceIn(0, items.lastIndex)
    val current = items[safeIndex]
    val rest = ArrayList<T>(items.size - 1)
    for (i in items.indices) {
        if (i != safeIndex) rest.add(items[i])
    }
    for (i in rest.lastIndex downTo 1) {
        val j = random.nextInt(i + 1)
        val tmp = rest[i]
        rest[i] = rest[j]
        rest[j] = tmp
    }
    val out = ArrayList<T>(items.size)
    out.add(current)
    out.addAll(rest)
    return out
}

/**
 * Restore the pre-shuffle order while respecting tracks removed or appended while shuffled.
 * Returns the restored list and the new index of the currently playing item.
 */
internal fun <T> unshuffleQueue(
    originalItems: List<T>,
    currentItems: List<T>,
    currentIndex: Int,
    keyOf: (T) -> String
): Pair<List<T>, Int> {
    if (currentItems.isEmpty()) return emptyList<T>() to 0
    val safeIndex = currentIndex.coerceIn(0, currentItems.lastIndex)
    val activeKey = keyOf(currentItems[safeIndex])
    if (originalItems.isEmpty()) return currentItems to safeIndex

    // Count occurrences still present in currentItems (supports duplicate keys safely).
    val remainingCounts = HashMap<String, Int>(currentItems.size)
    val byKey = HashMap<String, ArrayDeque<T>>(currentItems.size)
    for (item in currentItems) {
        val k = keyOf(item)
        remainingCounts[k] = (remainingCounts[k] ?: 0) + 1
        byKey.getOrPut(k) { ArrayDeque() }.addLast(item)
    }

    val restored = ArrayList<T>(currentItems.size)
    for (orig in originalItems) {
        val k = keyOf(orig)
        val count = remainingCounts[k] ?: 0
        if (count > 0) {
            remainingCounts[k] = count - 1
            val live = byKey[k]?.removeFirstOrNull() ?: orig
            restored.add(live)
        }
    }
    // Preserve any items added (Play Next / Add to End) while shuffled.
    for (item in currentItems) {
        val k = keyOf(item)
        val count = remainingCounts[k] ?: 0
        if (count > 0) {
            remainingCounts[k] = count - 1
            val live = byKey[k]?.removeFirstOrNull() ?: item
            restored.add(live)
        }
    }

    val targetIndex = restored.indexOfFirst { keyOf(it) == activeKey }.coerceAtLeast(0)
    return restored to targetIndex
}

/** Decide which queue index to prefetch next given repeat mode; null when no prefetch is needed. */
internal fun nextPrefetchIndex(currentIndex: Int, count: Int, repeatMode: Int): Int? {
    if (count <= 1 || currentIndex !in 0 until count) return null
    if (repeatMode == Player.REPEAT_MODE_ONE) return null
    return when {
        currentIndex + 1 < count -> currentIndex + 1
        repeatMode == Player.REPEAT_MODE_ALL -> 0
        else -> null
    }
}
