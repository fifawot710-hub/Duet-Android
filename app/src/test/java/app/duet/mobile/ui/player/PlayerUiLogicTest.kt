package app.duet.mobile.ui.player

import androidx.media3.common.Player
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.ui.shouldExitOnBack
import app.duet.mobile.ui.settings.accountsSummary
import app.duet.mobile.ui.settings.formatSyncTime
import app.duet.mobile.ui.settings.playlistCountLabel
import org.junit.Assert.*
import org.junit.Test

class PlayerUiLogicTest : app.duet.mobile.LocalizedTest() {
    @Test fun coverLookupMapsYandexPreviewAndVkAndIgnoresInsecureUrls() {
        val tracks = listOf(
            Track(Source.YANDEX, "101", "Песня 1", "Автор 1", 180_000L, coverUrl = "https://img.example.invalid/y1.jpg"),
            Track(Source.VK, "-5_202", "Песня 2", "Автор 2", 200_000L, coverUrl = "https://img.example.invalid/v2.jpg"),
            Track(Source.VK, "-5_203", "Без обложки", "Автор 3", 150_000L, coverUrl = null),
            Track(Source.YANDEX, "104", "Небезопасная", "Автор 4", 150_000L, coverUrl = "http://img.example.invalid/bad.jpg")
        )
        val lookup = buildCoverLookup(tracks)

        assertEquals("https://img.example.invalid/y1.jpg", lookup["yandex/101"])
        assertEquals("https://img.example.invalid/y1.jpg", lookup["preview/101"])
        assertEquals("https://img.example.invalid/v2.jpg", lookup["vk/-5_202"])
        assertNull(lookup["vk/-5_203"])
        assertNull(lookup["yandex/104"])
    }

    @Test fun resolveCoverUrlPrefersItemArtworkAndFallsBackToLibraryLookup() {
        val lookup = mapOf(
            "yandex/101" to "https://img.example.invalid/from-library.jpg",
            "vk/-1_55" to "https://img.example.invalid/vk-library.jpg"
        )
        // Direct artworkUri wins when valid HTTPS.
        assertEquals(
            "https://img.example.invalid/direct.jpg",
            resolveCoverUrl("https://img.example.invalid/direct.jpg", "yandex/101", lookup)
        )
        // Restored queue item without coverUrl falls back to library lookup.
        assertEquals(
            "https://img.example.invalid/from-library.jpg",
            resolveCoverUrl(null, "yandex/101", lookup)
        )
        assertEquals(
            "https://img.example.invalid/vk-library.jpg",
            resolveCoverUrl("http://insecure.example.invalid/x.jpg", "vk/-1_55", lookup)
        )
        assertNull(resolveCoverUrl(null, "vk/-1_999", lookup))
    }

    @Test fun repeatModeCyclesAndCanSkipNextRespectsBoundaries() {
        assertEquals(Player.REPEAT_MODE_ALL, nextRepeatMode(Player.REPEAT_MODE_OFF))
        assertEquals(Player.REPEAT_MODE_ONE, nextRepeatMode(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_OFF, nextRepeatMode(Player.REPEAT_MODE_ONE))

        assertFalse(canSkipNext(0, 0, Player.REPEAT_MODE_OFF))
        assertFalse(canSkipNext(0, 1, Player.REPEAT_MODE_ALL))
        assertTrue(canSkipNext(0, 3, Player.REPEAT_MODE_OFF))
        assertFalse(canSkipNext(2, 3, Player.REPEAT_MODE_OFF))
        assertTrue(canSkipNext(2, 3, Player.REPEAT_MODE_ALL))
    }

    @Test fun coverCacheRedirectResolutionAllowsOnlyHttpsWithoutUserInfo() {
        assertEquals(
            "https://cdn2.example.invalid/art/400x400.jpg",
            CoverCache.resolveHttpsRedirect("https://cdn1.example.invalid/a", "https://cdn2.example.invalid/art/400x400.jpg")
        )
        assertEquals(
            "https://cdn1.example.invalid/v2/cover.jpg",
            CoverCache.resolveHttpsRedirect("https://cdn1.example.invalid/v1/cover.jpg", "/v2/cover.jpg")
        )
        assertNull(CoverCache.resolveHttpsRedirect("https://cdn1.example.invalid/a", "http://cdn2.example.invalid/a.jpg"))
        assertNull(CoverCache.resolveHttpsRedirect("https://cdn1.example.invalid/a", "https://user:pass@cdn2.example.invalid/a.jpg"))
        assertNull(CoverCache.resolveHttpsRedirect("https://cdn1.example.invalid/a", ""))
        assertNull(CoverCache.resolveHttpsRedirect("https://cdn1.example.invalid/a", null))
    }

    @Test fun isTrackActiveMatchesYandexFullPreviewAndVkKeysOnly() {
        val ya = Track(Source.YANDEX, "101", "Песня", "Автор", 180_000L)
        val vk = Track(Source.VK, "-5_202", "Песня", "Автор", 180_000L)

        assertTrue(isTrackActive(ya, "yandex/101"))
        assertTrue(isTrackActive(ya, "preview/101"))
        assertFalse(isTrackActive(ya, "yandex/102"))
        assertFalse(isTrackActive(ya, "vk/101"))
        assertFalse(isTrackActive(ya, null))

        assertTrue(isTrackActive(vk, "vk/-5_202"))
        assertFalse(isTrackActive(vk, "vk/-5_203"))
        assertFalse(isTrackActive(vk, "yandex/202"))
    }

    @Test fun queueDragHelpersMoveItemAndTrackActiveIndexAccurately() {
        val list = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "C", "A", "D"), moveItem(list, 0, 2))
        assertEquals(listOf("A", "D", "B", "C"), moveItem(list, 3, 1))
        assertEquals(list, moveItem(list, 1, 1))
        assertEquals(list, moveItem(list, -1, 2))

        // Active track at index 1 ("B"):
        assertEquals(3, adjustedActiveIndex(originalActive = 1, dragFrom = 1, dragTo = 3))
        assertEquals(0, adjustedActiveIndex(originalActive = 1, dragFrom = 0, dragTo = 2))
        assertEquals(2, adjustedActiveIndex(originalActive = 1, dragFrom = 3, dragTo = 0))
        assertEquals(1, adjustedActiveIndex(originalActive = 1, dragFrom = 2, dragTo = 3))
    }

    @Test fun accountsSummaryDescribesConnectedServicesClearly() {
        assertEquals(app.duet.mobile.R.string.accounts_hint, accountsSummary(emptySet()))
        assertEquals(app.duet.mobile.R.string.ya_connected, accountsSummary(setOf(Source.YANDEX)))
        assertEquals(app.duet.mobile.R.string.vk_connected, accountsSummary(setOf(Source.VK)))
        assertEquals(app.duet.mobile.R.string.both_connected, accountsSummary(setOf(Source.YANDEX, Source.VK)))
    }

    @Test fun syncTimeAndPlaylistCountLabelsFormatProperly() {
        val now = 1_700_000_000_000L
        assertEquals("Ещё не синхронизировано", formatSyncTime(null, now))
        assertEquals("Обновлено только что", formatSyncTime(now - 25_000L, now))
        assertEquals("Обновлено 5 мин назад", formatSyncTime(now - 5 * 60_000L, now))
        assertTrue(formatSyncTime(now - 2 * 3600_000L, now).startsWith("Обновлено в "))

        assertEquals("0 плейлистов", playlistCountLabel(0))
        assertEquals("1 плейлист", playlistCountLabel(1))
        assertEquals("3 плейлиста", playlistCountLabel(3))
        assertEquals("12 плейлистов", playlistCountLabel(12))
        assertEquals("21 плейлист", playlistCountLabel(21))
    }

    @Test fun doubleBackExitRequiresSecondPressWithinWindow() {
        assertFalse(shouldExitOnBack(lastBackMs = 0L, nowMs = 1_000L))
        assertTrue(shouldExitOnBack(lastBackMs = 1_000L, nowMs = 2_500L))
        assertTrue(shouldExitOnBack(lastBackMs = 1_000L, nowMs = 3_000L))
        assertFalse(shouldExitOnBack(lastBackMs = 1_000L, nowMs = 3_001L))
        assertFalse(shouldExitOnBack(lastBackMs = 5_000L, nowMs = 4_000L))
    }
}
