package app.duet.mobile

import app.duet.mobile.core.DuplicatePriority
import app.duet.mobile.core.LibrarySort
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.deduplicateTracks
import app.duet.mobile.core.primaryArtistName
import app.duet.mobile.core.sortLibraryTracks
import app.duet.mobile.settings.AppSettings
import app.duet.mobile.settings.AudioQuality
import app.duet.mobile.sources.yandex.YandexDownloadCandidate
import app.duet.mobile.sources.yandex.pickYandexDownloadCandidate
import org.junit.Assert.*
import org.junit.Test

class LibraryExtrasTest {

    @Test fun settingsDefaultsMatchAgreedPolicy() {
        val defaults = AppSettings()
        assertEquals(AudioQuality.STANDARD, defaults.audioQuality)
        assertEquals(192, defaults.audioQuality.targetKbps)
        assertFalse(defaults.hideDuplicates)
        assertFalse(defaults.autoplaySimilar)
        assertFalse(defaults.swipeListRightPlayNext)
        assertFalse(defaults.swipeListLeftAddEnd)
        assertFalse(defaults.swipeCoverNext)
        assertFalse(defaults.swipeCoverPrev)
        assertEquals(LibrarySort.ADDED_DESC, defaults.librarySort)
    }

    @Test fun yandexBitratePickerRespectsEconomyStandardHighAndFallback() {
        val offered = listOf(
            YandexDownloadCandidate("https://cdn/64", "mp3", 64),
            YandexDownloadCandidate("https://cdn/192", "mp3", 192),
            YandexDownloadCandidate("https://cdn/320", "mp3", 320),
            YandexDownloadCandidate("https://cdn/aac256", "aac", 256)
        )

        assertEquals(64, pickYandexDownloadCandidate(offered, AudioQuality.ECONOMY.targetKbps)?.bitrateKbps)
        assertEquals(192, pickYandexDownloadCandidate(offered, AudioQuality.STANDARD.targetKbps)?.bitrateKbps)
        assertEquals(320, pickYandexDownloadCandidate(offered, AudioQuality.HIGH.targetKbps)?.bitrateKbps)

        // When no track bitrate is <= 128, fall back gracefully to the lowest available MP3.
        val onlyHigh = listOf(
            YandexDownloadCandidate("https://cdn/192", "mp3", 192),
            YandexDownloadCandidate("https://cdn/320", "mp3", 320)
        )
        assertEquals(192, pickYandexDownloadCandidate(onlyHigh, AudioQuality.ECONOMY.targetKbps)?.bitrateKbps)
        assertNull(pickYandexDownloadCandidate(emptyList(), 192))
    }

    @Test fun deduplicateTracksRespectsPriorityAvailabilityDownloadsAndDurationWindow() {
        val ya = Track(Source.YANDEX, "1", "Всё идёт по плану", "Егор Летов", 180_000L, available = true)
        val vk = Track(Source.VK, "-1_1", "Все идет по плану", "Егор Летов", 182_000L, available = true)
        val remixVk = Track(Source.VK, "-1_2", "Все идет по плану", "Егор Летов", 240_000L, available = true)
        val yaUnavail = Track(Source.YANDEX, "2", "Песня 2", "Артист", 200_000L, available = false)
        val vkAvail = Track(Source.VK, "-2_1", "Песня 2", "Артист", 200_000L, available = true)

        val yaPref = deduplicateTracks(listOf(ya, vk, remixVk), emptySet(), DuplicatePriority.YANDEX_FIRST)
        assertEquals(1, yaPref.hiddenCount)
        assertEquals(listOf(ya.key, remixVk.key), yaPref.tracks.map { it.key })

        val vkPref = deduplicateTracks(listOf(ya, vk, remixVk), emptySet(), DuplicatePriority.VK_FIRST)
        assertEquals(1, vkPref.hiddenCount)
        assertEquals(listOf(vk.key, remixVk.key), vkPref.tracks.map { it.key })

        // Downloaded VK copy wins over non-downloaded Yandex even under YANDEX_FIRST.
        val dlWins = deduplicateTracks(listOf(ya, vk), setOf(vk.key), DuplicatePriority.YANDEX_FIRST)
        assertEquals(listOf(vk.key), dlWins.tracks.map { it.key })

        // Available VK copy always beats unavailable Yandex copy.
        val availWins = deduplicateTracks(listOf(yaUnavail, vkAvail), emptySet(), DuplicatePriority.YANDEX_FIRST)
        assertEquals(listOf(vkAvail.key), availWins.tracks.map { it.key })
    }

    @Test fun sortLibraryTracksHandlesAllModes() {
        val t1 = Track(Source.YANDEX, "1", "Яблоко", "Борис", 100_000L)
        val t2 = Track(Source.VK, "-1_2", "Арбуз", "Алиса", 100_000L)
        val t3 = Track(Source.LOCAL, "loc1", "Вишня", "", 100_000L)
        val list = listOf(t1, t2, t3)

        assertEquals(listOf(t1, t2, t3), sortLibraryTracks(list, LibrarySort.ADDED_DESC, emptySet()))
        assertEquals(listOf(t3, t2, t1), sortLibraryTracks(list, LibrarySort.ADDED_ASC, emptySet()))
        assertEquals(listOf(t2, t3, t1), sortLibraryTracks(list, LibrarySort.TITLE_ASC, emptySet()))
        assertEquals(listOf(t2, t1, t3), sortLibraryTracks(list, LibrarySort.ARTIST_ASC, emptySet()))
        assertEquals(listOf(t2, t3, t1), sortLibraryTracks(list, LibrarySort.DOWNLOADED_FIRST, setOf(t2.key)))
    }

    @Test fun primaryArtistNameExtractsFirstArtist() {
        assertEquals("Егор Летов", primaryArtistName("Егор Летов, Гражданская Оборона"))
        assertEquals("Кино", primaryArtistName("Кино & Виктор Цой"))
        assertEquals("", primaryArtistName("   "))
    }
}
