package app.duet.mobile.database

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.sources.SessionExpiredError
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val MASS_DROP_MIN_PREVIOUS = 20
internal const val MASS_DROP_MAX_PERCENT = 20

/** Protect a substantial local library from a sudden server-side empty or severely truncated response. */
internal fun isSuspiciousDrop(previousCount: Int, newCount: Int): Boolean {
    if (previousCount < MASS_DROP_MIN_PREVIOUS) return false
    if (newCount >= previousCount) return false
    return (previousCount - newCount) * 100 > previousCount * MASS_DROP_MAX_PERCENT
}

/** Only a verified service identity can own a snapshot. Never use a display name or a default user. */
@ConsistentCopyVisibility
internal data class LibraryOwner private constructor(val service: Source, val key: String) {
    companion object {
        fun from(service: Source, accountId: String?): LibraryOwner? {
            val id = accountId?.takeIf { it.isNotBlank() } ?: return null
            val bytes = MessageDigest.getInstance("SHA-256").digest("${service.name}:$id".toByteArray())
            return LibraryOwner(service, bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') })
        }
    }
}

/** Null is a cache miss. An empty list is a successfully loaded empty account. */
internal interface LibraryStore {
    fun read(owner: LibraryOwner): List<Track>?
    fun replace(owner: LibraryOwner, tracks: List<Track>)
}

internal class FetchedLibrary(val tracks: List<Track>, val complete: Boolean = true)

internal enum class LibraryIssue { NETWORK, INCOMPLETE, MASS_DROP, STORAGE, NO_OWNER, AUTH_EXPIRED }
internal data class DropProposal(val owner: LibraryOwner, val before: List<String>, val after: List<String>)
internal data class LibraryPart(
    val tracks: List<Track>, val issue: LibraryIssue? = null, val proposal: DropProposal? = null
)

/** Fetch on the source's dispatcher, store on IO, deliver on the caller's dispatcher.
 * A late response can only target the owner captured before the first suspension. */
internal class LibraryRepository(private val store: LibraryStore) {
    suspend fun refresh(
        service: Source,
        owner: LibraryOwner?,
        previous: List<Track>?,
        fetch: suspend () -> FetchedLibrary,
        show: (LibraryPart) -> Unit
    ) = refresh(service, owner, previous, approved = null, fetch = { _ -> fetch() }, show = show)

    suspend fun refresh(
        service: Source,
        owner: LibraryOwner?,
        previous: List<Track>?,
        approved: DropProposal?,
        cacheOnly: Boolean = false,
        fetch: suspend (known: List<Track>) -> FetchedLibrary,
        show: (LibraryPart) -> Unit
    ) {
        require(owner == null || owner.service == service)
        var readFailed = false
        val persisted = if (owner == null) null else try {
            withContext(Dispatchers.IO) { store.read(owner) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
            null
        }
        currentCoroutineContext().ensureActive()
        // A temporary in-memory result from a failed read must not become the
        // baseline for truncating a larger saved library when storage recovers.
        val cached = when {
            previous == null -> persisted
            persisted != null && persisted.size > previous.size -> persisted
            else -> previous
        }
        if (cached != null) show(LibraryPart(cached))
        if (cacheOnly) return

        val result = try {
            val response = fetch(cached.orEmpty())
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.Default) {
                require(response.tracks.all { it.source == service })
                FetchedLibrary(response.tracks.distinctBy { it.id }, response.complete)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SessionExpiredError) {
            currentCoroutineContext().ensureActive()
            show(LibraryPart(cached.orEmpty(), LibraryIssue.AUTH_EXPIRED))
            return
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            show(LibraryPart(cached.orEmpty(), if (readFailed) LibraryIssue.STORAGE else LibraryIssue.NETWORK))
            return
        }

        val previousCount = cached?.size ?: 0
        val proposal = if (owner != null && isSuspiciousDrop(previousCount, result.tracks.size))
            DropProposal(owner, cached.orEmpty().map { it.id }, result.tracks.map { it.id })
        else null
        val part = when {
            !result.complete -> LibraryPart(cached ?: result.tracks, LibraryIssue.INCOMPLETE)
            readFailed -> LibraryPart(cached ?: result.tracks, LibraryIssue.STORAGE)
            proposal != null && proposal != approved ->
                LibraryPart(cached.orEmpty(), LibraryIssue.MASS_DROP, proposal)
            owner == null -> LibraryPart(result.tracks, LibraryIssue.NO_OWNER)
            else -> try {
                if (persisted != result.tracks) withContext(Dispatchers.IO) {
                    ensureActive()
                    store.replace(owner, result.tracks)
                }
                LibraryPart(result.tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Storage failures must not hide a successful live library.
                LibraryPart(result.tracks, LibraryIssue.STORAGE)
            }
        }
        currentCoroutineContext().ensureActive()
        show(part)
    }
}
