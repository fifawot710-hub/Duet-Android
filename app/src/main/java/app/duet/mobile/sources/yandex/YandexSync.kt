package app.duet.mobile.sources.yandex

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.FetchedLibrary

internal data class YandexLikedRefs(val revision: Long?, val refs: List<String>)

internal data class YandexSyncResult(
    val library: FetchedLibrary,
    val revision: Long?,
    val hydratedCount: Int
)

/**
 * Fast diff sync for Yandex Music likes:
 * 1. Fetch lightweight refs + revision in a single request.
 * 2. When not forced and all track IDs in exact order already match `known`, skip `/tracks` hydration.
 * 3. When not forced and only some IDs are new, hydrate only the missing IDs and reuse known metadata.
 * 4. When forced (manual refresh), re-hydrate all IDs so `available` flags and metadata refresh cleanly.
 */
internal suspend fun syncYandexLibrary(
    known: List<Track>,
    lastRevision: Long?,
    force: Boolean,
    fetchRefs: suspend () -> YandexLikedRefs,
    hydrate: suspend (List<String>) -> List<Track>
): YandexSyncResult {
    val liked = fetchRefs()
    val uniqueRefs = ArrayList<String>(liked.refs.size)
    val orderedIds = ArrayList<String>(liked.refs.size)
    val seen = HashSet<String>(liked.refs.size)
    for (ref in liked.refs) {
        val id = ref.substringBefore(':')
        if (id.isNotBlank() && seen.add(id)) {
            uniqueRefs.add(ref)
            orderedIds.add(id)
        }
    }

    if (orderedIds.isEmpty()) {
        return YandexSyncResult(FetchedLibrary(emptyList(), complete = true), liked.revision, hydratedCount = 0)
    }

    val yandexKnown = known.filter { it.source == Source.YANDEX }
    if (!force && yandexKnown.size == orderedIds.size) {
        val sameOrder = yandexKnown.indices.all { i -> yandexKnown[i].id == orderedIds[i] }
        val revisionUnchanged = liked.revision != null && lastRevision != null && liked.revision == lastRevision
        if (sameOrder && (revisionUnchanged || lastRevision == null)) {
            return YandexSyncResult(FetchedLibrary(yandexKnown, complete = true), liked.revision, hydratedCount = 0)
        }
    }

    if (!force && yandexKnown.isNotEmpty()) {
        val knownById = yandexKnown.associateBy { it.id }
        val missingRefs = uniqueRefs.filter { it.substringBefore(':') !in knownById }
        val fetchedById = if (missingRefs.isEmpty()) emptyMap() else hydrate(missingRefs).associateBy { it.id }
        val merged = ArrayList<Track>(orderedIds.size)
        for (id in orderedIds) {
            val track = knownById[id] ?: fetchedById[id]
            if (track != null) merged.add(track)
        }
        val complete = merged.size == orderedIds.size
        return YandexSyncResult(FetchedLibrary(merged, complete), liked.revision, hydratedCount = missingRefs.size)
    }

    val fetched = hydrate(uniqueRefs)
    val fetchedById = fetched.associateBy { it.id }
    val ordered = orderedIds.mapNotNull { fetchedById[it] }
    val complete = ordered.size == orderedIds.size
    return YandexSyncResult(FetchedLibrary(ordered, complete), liked.revision, hydratedCount = uniqueRefs.size)
}
