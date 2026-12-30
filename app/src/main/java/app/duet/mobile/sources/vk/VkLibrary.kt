package app.duet.mobile.sources.vk

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Track
import app.duet.mobile.database.FetchedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val VK_PAGE_SIZE = 200
private const val MAX_PAGES = 60
private const val PAGE_CONCURRENCY = 4
private const val MAX_MISSING_PERCENT = 2

internal class VkAudioPage(val tracks: List<Track>, val total: Int, val received: Int = tracks.size)

/** Collection pages count rows on the server, including records omitted by the parser. */
internal suspend fun loadVkCollection(fetch: suspend (Int) -> VkAudioPage): List<Track> {
    val result = linkedMapOf<String, Track>()
    var offset = 0
    repeat(MAX_PAGES) {
        val page = fetch(offset)
        val before = result.size
        for (track in page.tracks) result.putIfAbsent(track.id, track)
        if (page.received !in 0..VK_PAGE_SIZE) throw java.io.IOException(appText(R.string.msg_invalid_vk_page_size))
        offset += page.received
        if (offset >= page.total) return result.values.toList()
        if (page.received == 0 || (page.tracks.isNotEmpty() && result.size == before)) {
            throw java.io.IOException(appText(R.string.msg_vk_returned_an_incomplete_list_try))
        }
    }
    throw java.io.IOException(appText(R.string.msg_more_than_tracks_in_vk_collection, MAX_PAGES * VK_PAGE_SIZE))
}

/** The counter can include unavailable tracks. Never use global tolerance to excuse
 * a missing page, a repeated page or a changing total during a paginated read. */
internal suspend fun loadVkLibrary(
    backoff: suspend (Long) -> Unit = { delay(it) },
    fetch: suspend (Int) -> VkAudioPage
): FetchedLibrary = coroutineScope {
    suspend fun page(offset: Int, expectedTotal: Int? = null): VkAudioPage {
        for (attempt in 1..3) {
            try {
                val result = fetch(offset)
                val total = expectedTotal ?: result.total
                require(total >= 0)
                val expected = minOf(VK_PAGE_SIZE, total - offset)
                val size = result.tracks.size
                if (attempt == 3 || (result.total == total && size <= expected && size * 2 >= expected))
                    return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 3) throw e
            }
            backoff(400L * attempt)
        }
        error("Unreachable")
    }

    val first = page(0)
    val total = first.total
    val gate = Semaphore(PAGE_CONCURRENCY)
    val limit = minOf(total, MAX_PAGES * VK_PAGE_SIZE)
    val rest = (VK_PAGE_SIZE until limit step VK_PAGE_SIZE).map { offset ->
        async { gate.withPermit { page(offset, total) } }
    }.awaitAll()

    // awaitAll preserves request order. Check distinct IDs, not titles or raw row counts.
    val seen = HashSet<String>()
    val tracks = ArrayList<Track>(limit)
    var valid = limit == total
    for ((index, batch) in (listOf(first) + rest).withIndex()) {
        val expected = minOf(VK_PAGE_SIZE, total - index * VK_PAGE_SIZE)
        val before = tracks.size
        for (track in batch.tracks) if (seen.add(track.id)) tracks.add(track)
        val added = tracks.size - before
        if (batch.total != total || batch.tracks.size > expected || added * 2 < expected) valid = false
    }
    val complete = valid && (total - tracks.size) * 100 <= total * MAX_MISSING_PERCENT
    FetchedLibrary(tracks, complete)
}
