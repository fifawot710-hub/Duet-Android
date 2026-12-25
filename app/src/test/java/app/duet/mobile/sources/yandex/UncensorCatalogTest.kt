package app.duet.mobile.sources.yandex

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UncensorCatalogTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun buildUncensorUrlValidatesHttpsNumericIdAndVersion() {
        assertEquals(
            "https://cdn.example.invalid/tracks/25319594",
            buildUncensorUrl("cdn.example.invalid/tracks/%%", "25319594")
        )
        assertEquals(
            "https://cdn.example.invalid/tracks/41502790?v=1796720204",
            buildUncensorUrl("https://cdn.example.invalid/tracks/%%", "41502790", "1796720204")
        )
        assertNull(buildUncensorUrl("http://cdn.example.invalid/tracks/%%", "25319594"))
        assertNull(buildUncensorUrl("https://user:pass@cdn.example.invalid/tracks/%%", "25319594"))
        assertNull(buildUncensorUrl("cdn.example.invalid/tracks/%%", "not-a-number"))
        assertNull(buildUncensorUrl("", "25319594"))
    }

    @Test fun catalogCachesToDiskRespectsEtagAndBypassesFailedIds() {
        val cacheDir = folder.newFolder("cache")
        var clock = 1_000_000L
        var fetchCalls = 0
        val sentEtags = mutableListOf<String?>()

        val parseStub: (String) -> Map<String, String> = { raw ->
            raw.lines().mapNotNull { line ->
                val parts = line.split('=', limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else null
            }.toMap()
        }

        val cat1 = UncensorCatalog(
            cacheDirectory = cacheDir,
            indexUrl = "https://index.example.invalid/list_v2.json",
            refreshIntervalMs = 60_000L,
            nowMs = { clock },
            parse = parseStub,
            fetchRemote = { _, etag ->
                fetchCalls++
                sentEtags.add(etag)
                when (fetchCalls) {
                    1 -> UncensorFetchOutcome.Updated(
                        body = "101=https://cdn.example.invalid/tracks/101\n202=https://cdn.example.invalid/tracks/202?v=5",
                        etag = "\"etag-1\""
                    )
                    2 -> UncensorFetchOutcome.NotModified
                    else -> UncensorFetchOutcome.Failed
                }
            }
        )

        // First load fetches remotely and saves cache + ETag.
        cat1.loadAndRefreshIfStale()
        assertEquals(1, fetchCalls)
        assertEquals(listOf<String?>(null), sentEtags)
        assertEquals("https://cdn.example.invalid/tracks/101", cat1.urlFor("101"))
        assertEquals("https://cdn.example.invalid/tracks/202?v=5", cat1.urlFor("202"))
        assertNull(cat1.urlFor("999"))

        // Second call within TTL uses memory and skips network.
        clock += 10_000L
        cat1.loadAndRefreshIfStale()
        assertEquals(1, fetchCalls)

        // New instance after app restart loads from disk immediately and refreshes with ETag once stale.
        clock += 70_000L
        val cat2 = UncensorCatalog(
            cacheDirectory = cacheDir,
            indexUrl = "https://index.example.invalid/list_v2.json",
            refreshIntervalMs = 60_000L,
            nowMs = { clock },
            parse = parseStub,
            fetchRemote = { _, etag ->
                fetchCalls++
                sentEtags.add(etag)
                UncensorFetchOutcome.NotModified
            }
        )
        cat2.loadAndRefreshIfStale()
        assertEquals(2, fetchCalls)
        assertEquals(listOf(null, "\"etag-1\""), sentEtags)
        assertEquals("https://cdn.example.invalid/tracks/101", cat2.urlFor("101"))

        // Marking a track failed bypasses uncensoring for fallback to Yandex.
        cat2.markFailed("101")
        assertNull(cat2.urlFor("101"))
        assertFalse(cat2.has("101"))
        assertTrue(cat2.has("202"))
    }
}
