package app.duet.mobile.playback

import app.duet.mobile.core.AlbumItem
import app.duet.mobile.core.ArtistItem
import app.duet.mobile.core.GlobalSearchResult
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveFeedbackEvent
import app.duet.mobile.core.WaveMode
import app.duet.mobile.core.filteredByService
import app.duet.mobile.security.VkDislikedStore
import app.duet.mobile.sources.vk.parseVkAddResult
import app.duet.mobile.sources.yandex.buildYandexWaveTuning
import app.duet.mobile.sync.Library
import app.duet.mobile.sync.parseMediaKey
import app.duet.mobile.ui.collection.trackCountLabel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Stage5FeatureTest : app.duet.mobile.LocalizedTest() {
    @get:Rule val folder = TemporaryFolder()

    @Test fun favoritesRequireExactIdentityOrConfirmedVkCopy() {
        val myVkCopy = Track(Source.VK, "12345_999", "Всё идёт по плану", "Гражданская Оборона", 290_000L)
        val myYaTrack = Track(Source.YANDEX, "777", "Звезда по имени Солнце", "Кино", 225_000L)
        val lib = Library(tracks = listOf(myYaTrack, myVkCopy))

        val otherRecording = myVkCopy.copy(id = "-20001_555")
        assertFalse(lib.isLiked(otherRecording))
        assertNull(lib.findLikedTwin(otherRecording))
        assertFalse(lib.isLiked(myYaTrack.copy(id = "778")))
        assertTrue(lib.isLiked(myYaTrack.copy(title = "Other title")))
        assertTrue(lib.isLiked(myVkCopy))
        val linked = lib.copy(vkCopies = mapOf(otherRecording.id to myVkCopy.id))
        assertEquals(myVkCopy, linked.findLikedTwin(otherRecording))
        assertNull(linked.copy(tracks = listOf(myYaTrack)).findLikedTwin(otherRecording))
        assertNull(linked.findLikedTwin(otherRecording.copy(id = "-20001_556")))
        assertEquals(Source.VK to "-10_20", parseMediaKey("vk/-10_20"))
        assertEquals(Source.YANDEX to "123", parseMediaKey("yandex/123"))
        assertNull(parseMediaKey("sample/1"))
    }

    @Test fun vkDislikedStorePersistsDeduplicatesCapsAndRecoversFromCorruption() {
        val dir = folder.newFolder("vk-disliked")
        val store1 = VkDislikedStore(dir, maxEntries = 3)
        store1.add("-1_10")
        store1.add("-1_20")
        store1.add("-1_10") // duplicate moved to front
        store1.add("-1_30")
        store1.add("-1_40") // evicts oldest (-1_20)

        val store2 = VkDislikedStore(dir, maxEntries = 3)
        val loaded = store2.snapshot()
        assertEquals(setOf("-1_40", "-1_30", "-1_10"), loaded)
        assertFalse(store2.contains("-1_20"))

        store2.clear()
        assertTrue(VkDislikedStore(dir).snapshot().isEmpty())

        // Corrupt file degrades gracefully to empty set instead of throwing.
        java.io.File(dir, "vk-disliked.bin").writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(VkDislikedStore(dir).snapshot().isEmpty())
    }

    @Test fun waveSkipDuringTenMinutePauseReportsOnlyThirtySeconds() = runBlocking {
        var clock = 0L
        var sent: Int? = null
        val engine = WaveEngine(
            connectedServices = { setOf(Source.YANDEX) },
            fetchYandex = { listOf(Track(Source.YANDEX, "12", "Test", "A", 60000)) },
            fetchVk = { emptyList() },
            sendYandexFeedback = { event, _, seconds -> if (event == WaveFeedbackEvent.SKIP) sent = seconds },
            nowMs = { clock }
        )
        engine.start(WaveMode.YANDEX)
        engine.onTrackTransition("yandex/12", false)
        clock += 5000
        engine.onPlayingChanged(true)
        clock += 30000
        engine.onPlayingChanged(false)
        clock += 600000
        engine.onTrackTransition("yandex/13", false)
        assertEquals(30, sent)
    }

    @Test fun waveEngineInterleavesDeduplicatesRefillsAndSendsYandexFeedback() = runBlocking {
        var clock = 10_000L
        var yaCalls = 0
        var vkCalls = 0
        val afterIds = mutableListOf<String?>()
        val feedback = mutableListOf<Triple<WaveFeedbackEvent, String?, Int?>>()

        val engine = WaveEngine(
            connectedServices = { setOf(Source.YANDEX, Source.VK) },
            fetchYandex = { afterId ->
                yaCalls++
                afterIds.add(afterId)
                if (yaCalls == 1) listOf(
                    Track(Source.YANDEX, "1", "Я1", "А", 180_000L),
                    Track(Source.YANDEX, "2", "Я2", "А", 180_000L)
                ) else listOf(
                    Track(Source.YANDEX, "2", "Я2", "А", 180_000L), // duplicate filtered
                    Track(Source.YANDEX, "3", "Я3", "А", 180_000L)
                )
            },
            fetchVk = {
                vkCalls++
                if (vkCalls == 1) listOf(
                    Track(Source.VK, "-1_10", "V1", "Б", 180_000L),
                    Track(Source.VK, "-1_11", "V2", "Б", 180_000L, available = false) // unavailable filtered
                ) else listOf(
                    Track(Source.VK, "-1_12", "V3", "Б", 180_000L)
                )
            },
            sendYandexFeedback = { ev, id, sec -> feedback.add(Triple(ev, id, sec)) },
            nowMs = { clock },
            refillThreshold = 2
        )

        val first = engine.start(WaveMode.ALL)
        assertTrue(engine.status.active)
        assertEquals(WaveMode.ALL, engine.status.mode)
        // Interleaved Yandex + available VK only.
        assertEquals(listOf("YANDEX:1", "VK:-1_10", "YANDEX:2"), first.map { it.key })
        assertEquals(listOf<String?>(null), afterIds)
        assertEquals(listOf(Triple(WaveFeedbackEvent.RADIO_STARTED, null, null)), feedback)

        // Track 0 (Yandex 1) starts -> finishes after 45s -> moves to VK -> moves to Yandex 2.
        engine.onTrackTransition("yandex/1", autoEnded = false)
        clock += 7_000L // initial buffering
        engine.onPlayingChanged(true)
        clock += 30_000L
        engine.onPlayingChanged(false)
        clock += 600_000L
        engine.onPlayingChanged(false)
        engine.onPlayingChanged(true)
        clock += 15_000L
        engine.onTrackTransition("vk/-1_10", autoEnded = true)
        engine.onTrackTransition("yandex/2", autoEnded = true)
        clock += 12_000L
        engine.onTrackTransition("yandex/3", autoEnded = false)

        assertEquals(
            listOf(
                Triple(WaveFeedbackEvent.RADIO_STARTED, null, null),
                Triple(WaveFeedbackEvent.TRACK_STARTED, "1", null),
                Triple(WaveFeedbackEvent.TRACK_FINISHED, "1", 45),
                Triple(WaveFeedbackEvent.TRACK_STARTED, "2", null),
                Triple(WaveFeedbackEvent.SKIP, "2", 12),
                Triple(WaveFeedbackEvent.TRACK_STARTED, "3", null)
            ),
            feedback
        )

        // Refill triggers when remaining <= 2, passes last Yandex ID cursor ("2"), deduplicates YANDEX:2.
        assertTrue(engine.needsRefill(currentIndex = 1, itemCount = 3))
        assertFalse(engine.needsRefill(currentIndex = 0, itemCount = 10))
        val more = engine.fetchMore()
        assertEquals(listOf("YANDEX:3", "VK:-1_12"), more.map { it.key })
        assertEquals(listOf(null, "2"), afterIds)

        // Tuning change clears Yandex cursor so next refill starts fresh with new settings.
        engine.onTuningChanged()
        engine.fetchMore()
        assertEquals(listOf(null, "2", null), afterIds)

        engine.stop()
        assertFalse(engine.status.active)
    }

    @Test fun searchResultServiceFilteringAndYandexTuningOrderWork() {
        val raw = GlobalSearchResult(
            tracks = listOf(
                Track(Source.YANDEX, "1", "T1", "A", 100_000L),
                Track(Source.VK, "-1_2", "T2", "B", 100_000L)
            ),
            playlists = listOf(
                PlaylistItem(Source.YANDEX, "1:3", "Пл Я"),
                PlaylistItem(Source.VK, "1_2_", "Пл VK")
            ),
            albums = listOf(
                AlbumItem(Source.VK, "1_9_", "Альбом VK", "Исп")
            ),
            artists = listOf(
                ArtistItem(Source.YANDEX, "5", "Артист Я")
            ),
            errors = mapOf(Source.YANDEX to "errY", Source.VK to "errV")
        )
        val onlyVk = raw.filteredByService(Source.VK)
        assertEquals(1, onlyVk.tracks.size)
        assertEquals(Source.VK, onlyVk.tracks[0].source)
        assertEquals(1, onlyVk.playlists.size)
        assertEquals(1, onlyVk.albums.size)
        assertTrue(onlyVk.artists.isEmpty())
        assertEquals(mapOf(Source.VK to "errV"), onlyVk.errors)

        val tuning = buildYandexWaveTuning(
            values = mapOf("diversity" to "discover", "moodEnergy" to "active", "language" to "russian"),
            allowed = mapOf(
                "diversity" to listOf("default", "discover"),
                "language" to listOf("any", "russian", "not-russian"),
                "moodEnergy" to listOf("all", "active", "calm"),
                "unknownKey" to listOf("x")
            )
        )
        // Strictly ordered: Настроение -> Язык -> Подбор, ignoring unknown keys.
        assertEquals(listOf("moodEnergy", "language", "diversity"), tuning.groups.map { it.key })
        assertEquals("Настроение", tuning.groups[0].label)
        assertEquals("Бодрое", tuning.groups[0].choices.first { it.id == "active" }.label)
        assertEquals("Иностранный", tuning.groups[1].choices.first { it.id == "not-russian" }.label)
        assertEquals("Открытия", tuning.groups[2].choices.first { it.id == "discover" }.label)

        // Parse VK audio.add scalar fallback & plural helper.
        assertEquals("77_555", parseVkAddResult(555, "77"))
        assertEquals("1 трек", trackCountLabel(1))
        assertEquals("3 трека", trackCountLabel(3))
        assertEquals("12 треков", trackCountLabel(12))
        assertEquals("21 трек", trackCountLabel(21))
    }
}
