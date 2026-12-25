package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveFeedbackEvent
import app.duet.mobile.core.WaveMode
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.lyrics.LrclibClient
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.lyrics.LyricsSource
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.lyrics.activeLyricIndex
import app.duet.mobile.lyrics.parseLrc
import app.duet.mobile.playback.HistoryPeriod
import app.duet.mobile.playback.HistoryTracker
import app.duet.mobile.playback.TrackRescueRegistry
import app.duet.mobile.playback.TrackedPlayback
import app.duet.mobile.playback.WaveEngine
import app.duet.mobile.playback.computeHistoryStats
import app.duet.mobile.playback.pickTwinTrack
import app.duet.mobile.playback.qualifiesForHistory
import app.duet.mobile.playback.trackMatchKey
import app.duet.mobile.settings.AppSettings
import app.duet.mobile.sources.yandex.signYandexLyrics
import app.duet.mobile.updates.ReleaseAssetCandidate
import app.duet.mobile.updates.compareVersions
import app.duet.mobile.updates.evaluateRelease
import app.duet.mobile.updates.isTrustedGitHubApkUrl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Version11FeaturesTest {

    // ---- 1. Волна по треку ----

    @Test fun trackWaveYandexAdvancesCursorAndSkipsSeedDuplicate() = runBlocking {
        val seed = Track(Source.YANDEX, "100", "Всё идёт по плану", "Гражданская Оборона", 300_000L)
        val receivedAfter = mutableListOf<String?>()
        val feedback = mutableListOf<WaveFeedbackEvent>()

        val engine = WaveEngine(
            connectedServices = { setOf(Source.YANDEX) },
            fetchYandex = { emptyList() },
            fetchVk = { emptyList() },
            sendYandexFeedback = { ev, _, _ -> feedback.add(ev) },
            fetchYandexTrackWave = { seedId, afterId ->
                assertEquals("100", seedId)
                receivedAfter.add(afterId)
                if (afterId == "100") {
                    listOf(
                        seed, // duplicate of seed should be filtered out
                        Track(Source.YANDEX, "101", "Моя оборона", "Гражданская Оборона", 180_000L),
                        Track(Source.YANDEX, "102", "Зоопарк", "Гражданская Оборона", 170_000L)
                    )
                } else {
                    listOf(
                        Track(Source.YANDEX, "103", "Про дурачка", "Гражданская Оборона", 240_000L)
                    )
                }
            }
        )

        val first = engine.startTrackWave(seed)
        assertEquals(listOf("101", "102"), first.map { it.id })
        assertTrue(engine.status.active)
        assertEquals(WaveMode.YANDEX, engine.status.mode)
        assertEquals("Гражданская Оборона — Всё идёт по плану", engine.status.seedLabel)
        assertTrue(WaveFeedbackEvent.RADIO_STARTED in feedback)

        val more = engine.fetchMore()
        assertEquals(listOf("103"), more.map { it.id })
        assertEquals(listOf("100", "102"), receivedAfter)
    }

    @Test fun trackWaveVkAdvancesTargetAudio() = runBlocking {
        val seed = Track(Source.VK, "10_20", "Группа крови", "Кино", 285_000L)
        val targets = mutableListOf<String?>()

        val engine = WaveEngine(
            connectedServices = { setOf(Source.VK) },
            fetchYandex = { emptyList() },
            fetchVk = { emptyList() },
            sendYandexFeedback = { _, _, _ -> },
            fetchVkTrackWave = { _, afterId ->
                targets.add(afterId)
                if (afterId == "10_20") {
                    listOf(Track(Source.VK, "10_21", "Звезда по имени Солнце", "Кино", 225_000L))
                } else {
                    listOf(Track(Source.VK, "10_22", "Перемен", "Кино", 295_000L))
                }
            }
        )

        val first = engine.startTrackWave(seed)
        assertEquals(listOf("10_21"), first.map { it.id })
        val second = engine.fetchMore()
        assertEquals(listOf("10_22"), second.map { it.id })
        assertEquals(listOf("10_20", "10_21"), targets)
    }

    // ---- 2. Автоподмена недоступного трека ----

    @Test fun autoRescueDisabledByDefaultInSettings() {
        assertFalse(AppSettings().autoRescueUnavailable)
    }

    @Test fun trackMatcherMatchesTwinWithinFiveSecondsAndRejectsRemixes() {
        assertEquals(
            trackMatchKey("Кино", "Группа крови (Remastered 2020)"),
            trackMatchKey("КИНО feat. Prod.", "Группа крови [Live]")
        )

        val liveVersion = Track(Source.YANDEX, "1", "Группа крови", "Кино", 315_000L, available = true)
        val unavailableExact = Track(Source.YANDEX, "2", "Группа крови", "Кино", 285_000L, available = false)
        val studioTwin = Track(Source.YANDEX, "3", "Группа крови (2012 Remaster)", "Кино", 287_500L, available = true)

        val picked = pickTwinTrack("Группа крови", "Кино", 285_000L, listOf(liveVersion, unavailableExact, studioTwin))
        assertEquals("3", picked?.id)

        // Only distant remix available -> must return null.
        assertNull(pickTwinTrack("Группа крови", "Кино", 285_000L, listOf(liveVersion)))
    }

    @Test fun rescueRegistryTracksServiceAndClearsOnDisconnect() {
        TrackRescueRegistry.clearAll()
        val twin = Track(Source.YANDEX, "99", "Song", "Artist", 180_000L)
        TrackRescueRegistry.recordRescued("vk/1_2", twin)
        assertEquals(Source.YANDEX, TrackRescueRegistry.rescuedFrom("vk/1_2"))
        assertEquals("99", TrackRescueRegistry.twinFor("vk/1_2")?.id)

        TrackRescueRegistry.clearForService(Source.YANDEX)
        assertNull(TrackRescueRegistry.rescuedFrom("vk/1_2"))
        assertNull(TrackRescueRegistry.twinFor("vk/1_2"))
    }

    // ---- 3. Тексты песен (LRC + каскад) ----

    @Test fun parseLrcHandlesMultiTimestampsAndActiveLineIndex() {
        val raw = """
            [ar:Test Artist]
            [00:05.50]Первая строка
            [00:10.0][00:25.250]Припев
            [00:15.00]
            [00:18.00]Вторая строка
        """.trimIndent()
        val lines = parseLrc(raw)
        assertEquals(4, lines.size)
        assertEquals(5_500L, lines[0].atMs)
        assertEquals("Первая строка", lines[0].text)
        assertEquals(10_000L, lines[1].atMs)
        assertEquals("Припев", lines[1].text)
        assertEquals(18_000L, lines[2].atMs)
        assertEquals(25_250L, lines[3].atMs)

        assertEquals(-1, activeLyricIndex(lines, 1_000L))
        assertEquals(0, activeLyricIndex(lines, 5_400L)) // within 150ms look-ahead
        assertEquals(1, activeLyricIndex(lines, 12_000L))
        assertEquals(3, activeLyricIndex(lines, 40_000L))
    }

    @Test fun lrclibPayloadParsesSyncedAndSkipsInstrumental() {
        val synced = LrclibClient.buildLrclibLyrics(
            instrumental = false,
            syncedLyrics = "[00:02.00]Hello\n[00:06.50]World",
            plainLyrics = "Hello\nWorld"
        )
        assertNotNull(synced)
        assertTrue(synced!!.synced)
        assertEquals(LyricsSource.LRCLIB, synced.source)
        assertEquals(2, synced.lines.size)

        val instrumental = LrclibClient.buildLrclibLyrics(
            instrumental = true,
            syncedLyrics = null,
            plainLyrics = "ignored"
        )
        assertNull(instrumental)
    }

    @Test fun lyricsRepositoryCascadesVkToYandexTwinAndLrclibAndCaches() = runBlocking {
        var yaCalls = 0
        var lrcCalls = 0
        val repo = LyricsRepository(
            fetchYandexLyrics = { id ->
                yaCalls++
                if (id == "ya-twin") {
                    TrackLyrics("Line", parseLrc("[00:03.00]Line"), LyricsSource.YANDEX)
                } else null
            },
            fetchVkLyrics = { TrackLyrics("VK plain", emptyList(), LyricsSource.VK) },
            findYandexTwinId = { "ya-twin" },
            fetchLrclib = { _, _, _ -> lrcCalls++; null },
            isYandexConnected = { true },
            isVkConnected = { true }
        )
        val vkTrack = Track(Source.VK, "5_6", "Song", "Artist", 200_000L)
        val first = repo.load(vkTrack)
        assertEquals(LyricsSource.YANDEX, first?.source)
        assertTrue(first?.synced == true)
        assertEquals(1, yaCalls)
        assertEquals(0, lrcCalls)

        // Second call hits cache without extra network lookups.
        val cached = repo.load(vkTrack)
        assertEquals(first, cached)
        assertEquals(1, yaCalls)
    }

    @Test fun yandexLyricsSignatureIsDeterministicBase64() {
        val sig1 = signYandexLyrics("123456", 1_700_000_000L)
        val sig2 = signYandexLyrics("123456", 1_700_000_000L)
        val sig3 = signYandexLyrics("123456", 1_700_000_001L)
        assertEquals(sig1, sig2)
        assertNotEquals(sig1, sig3)
        assertTrue(sig1.length >= 40)
    }

    // ---- 4. История прослушиваний и статистика ----

    @Test fun historyTrackerRespectsThresholdStepCapAndEnabledFlag() {
        assertFalse(qualifiesForHistory(29_999L, 180_000L))
        assertTrue(qualifiesForHistory(30_000L, 180_000L))
        assertTrue(qualifiesForHistory(20_000L, 40_000L))
        assertFalse(qualifiesForHistory(10_000L, 40_000L))

        var now = 1_000L
        var enabled = true
        val saved = mutableListOf<PlayHistoryRow>()
        val tracker = HistoryTracker(
            isEnabled = { enabled },
            onCommit = { saved.add(it) },
            clockMs = { now },
            wallNowMs = { now }
        )

        val item = TrackedPlayback("yandex/1", Source.YANDEX, "1", "Track A", "Artist A", 200_000L, null, "LIBRARY")
        tracker.onTrackChanged(item)
        tracker.onPlayingChanged(true)
        // Simulate 4 ticks of 8 seconds (32s total).
        repeat(4) {
            now += 8_000L
            tracker.onHeartbeat()
        }
        tracker.onPlayingChanged(false)
        assertEquals(1, saved.size)
        assertEquals(32_000L, saved[0].listenedMs)

        // Subsequent flush must not duplicate the same play.
        tracker.flushCurrent()
        assertEquals(1, saved.size)

        // Sleep jump of 5 minutes in a single tick must be capped at 10s -> below 30s threshold.
        val item2 = TrackedPlayback("vk/1_2", Source.VK, "1_2", "Track B", "Artist B", 200_000L, null, "WAVE")
        tracker.onTrackChanged(item2)
        tracker.onPlayingChanged(true)
        now += 300_000L
        tracker.flushCurrent()
        assertEquals(1, saved.size)

        // Disabled setting prevents recording.
        enabled = false
        val item3 = TrackedPlayback("yandex/3", Source.YANDEX, "3", "Track C", "Artist C", 200_000L, null, "LIBRARY")
        tracker.onTrackChanged(item3)
        tracker.onPlayingChanged(true)
        repeat(4) {
            now += 8_000L
            tracker.onHeartbeat()
        }
        tracker.flushCurrent()
        assertEquals(1, saved.size)
    }

    @Test fun historyStatsAggregatesPlaysMinutesAndPeriods() {
        val now = 1_800_000_000_000L
        val old = now - 45L * 24L * 60L * 60L * 1000L
        val rows = listOf(
            PlayHistoryRow(1, "yandex/1", "YANDEX", "1", "Song One", "Band A", 180_000L, 120_000L, null, now - 10_000L, "LIBRARY", null),
            PlayHistoryRow(2, "vk/1_2", "VK", "1_2", "Song One (Remaster)", "Band A", 180_000L, 180_000L, null, now - 5_000L, "RESCUED", "YANDEX"),
            PlayHistoryRow(3, "yandex/2", "YANDEX", "2", "Old Song", "Band B", 180_000L, 240_000L, null, old, "WAVE", null)
        )

        val month = computeHistoryStats(rows, HistoryPeriod.MONTH, now)
        assertEquals(2, month.totalPlays)
        assertEquals(5, month.totalMinutes)
        assertEquals(1, month.yandexPlays)
        assertEquals(1, month.vkPlays)
        assertEquals(1, month.rescuedCount)
        assertEquals(1, month.topTracks.size) // both Song One merged by matchKey
        assertEquals(2, month.topTracks[0].plays)
        assertEquals("Band A", month.topArtists[0].name)

        val all = computeHistoryStats(rows, HistoryPeriod.ALL, now)
        assertEquals(3, all.totalPlays)
        assertEquals(9, all.totalMinutes)
    }

    // ---- 5. Автообновление с GitHub Releases ----

    @Test fun versionComparatorAndTrustedGithubHostsWorkSafely() {
        assertTrue(compareVersions("1.0", "0.1.33") > 0)
        assertTrue(compareVersions("1.1", "1.0") > 0)
        assertTrue(compareVersions("1.10", "1.2") > 0)
        assertEquals(0, compareVersions("v1.1", "1.1"))
        assertEquals(0, compareVersions("1.1-local", "1.1"))

        assertTrue(isTrustedGitHubApkUrl("https://github.com/fifawot710-hub/Duet-Android/releases/download/v1.1/DuetAndroid-1.1-release.apk"))
        assertTrue(isTrustedGitHubApkUrl("https://objects.githubusercontent.com/github-production-release-asset-123/file.apk"))
        assertFalse(isTrustedGitHubApkUrl("http://github.com/a/b.apk"))
        assertFalse(isTrustedGitHubApkUrl("https://evil.example.com/DuetAndroid-1.1-release.apk"))
        assertFalse(isTrustedGitHubApkUrl("https://user:pass@github.com/a/b.apk"))
    }

    @Test fun parseLatestReleasePrefersDuetAndroidReleaseApkAndSkipsOlderOrDraft() {
        val assets = listOf(
            ReleaseAssetCandidate(
                name = "DuetAndroid-1.2-debug.apk",
                downloadUrl = "https://github.com/fifawot710-hub/Duet-Android/releases/download/v1.2/DuetAndroid-1.2-debug.apk",
                sizeBytes = 5_000_000L
            ),
            ReleaseAssetCandidate(
                name = "DuetAndroid-1.2-release.apk",
                downloadUrl = "https://github.com/fifawot710-hub/Duet-Android/releases/download/v1.2/DuetAndroid-1.2-release.apk",
                sizeBytes = 2_650_000L
            )
        )

        val found = evaluateRelease(
            tagName = "v1.2",
            title = "Дуэт Android 1.2",
            notes = "Добавлены тексты и история",
            htmlUrl = "https://github.com/fifawot710-hub/Duet-Android/releases/tag/v1.2",
            isDraft = false,
            assets = assets,
            currentVersion = "1.1"
        )
        assertNotNull(found)
        assertEquals("1.2", found!!.versionName)
        assertEquals("DuetAndroid-1.2-release.apk", found.apkName)
        assertEquals(2_650_000L, found.apkSizeBytes)

        // Same or older version -> null.
        assertNull(evaluateRelease("v1.2", "", "", "", false, assets, currentVersion = "1.2"))
        assertNull(evaluateRelease("v1.2", "", "", "", false, assets, currentVersion = "1.3"))

        // Draft -> null.
        assertNull(evaluateRelease("v1.2", "", "", "", true, assets, currentVersion = "1.0"))
    }
}
