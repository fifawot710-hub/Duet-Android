package app.duet.mobile

import app.duet.mobile.core.*
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.playback.*
import app.duet.mobile.settings.AppSettings
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ListeningFeaturesTest {
    private val now = Instant.parse("2026-01-01T22:00:00Z").toEpochMilli()
    private val zone = ZoneOffset.ofHours(3)
    private fun row(source: Source, minutesAgo: Long, ms: Long, origin: String = "LIBRARY", title: String = "A") =
        PlayHistoryRow(mediaKey = source.name + title, service = source.name, trackId = if (source == Source.VK) "7_1" else "1", title = title,
            artist = "Sample, Guest", durationMs = 180_000, listenedMs = ms,
            playedAtMs = now - minutesAgo * 60_000, origin = origin)

    @Test fun daysFollowLocalMidnightAndSourcesIncludeFiles() {
        val rows = listOf(
            row(Source.YANDEX, 1, 45_000, "WAVE"),
            row(Source.VK, 61, 90_000, "TRACK_WAVE"),
            row(Source.LOCAL, 65, 60_000, title = "B"),
            row(Source.VK, 10_081, 360_000, title = "Old")
        )
        val week = computeHistoryStats(rows, HistoryPeriod.WEEK, now, zone)
        assertEquals(3, week.totalPlays)
        assertEquals(195_000L, week.totalMs)
        assertEquals(2, week.distinctTracks)
        assertEquals(1, week.distinctArtists)
        assertEquals(2, week.wavePlays)
        assertEquals(2, week.activeDays)
        assertEquals(LocalDate.of(2026,1,1), week.bestDate)
        assertEquals(150_000L, week.bestDayMs)
        assertEquals(mapOf("YANDEX" to 45_000L, "VK" to 90_000L, "LOCAL" to 60_000L), week.sourceMs)
        assertEquals(2, week.topTracks.first().plays)
        assertEquals(Source.YANDEX, week.topTracks.first().track.source)
        assertEquals(4, computeHistoryStats(rows, HistoryPeriod.MONTH, now, zone).totalPlays)
    }

    @Test fun emptyWeekAndLibraryOfFilesOnly() {
        // Now is Jan 2 at 01:00 local; Dec 27 at 00:00 is the first included instant.
        val file = row(Source.LOCAL, 6 * 1440L + 60L, 30_000)
        assertEquals(1, computeHistoryStats(listOf(file), HistoryPeriod.WEEK, now, zone).localPlays)
        val older = file.copy(playedAtMs = file.playedAtMs - 1)
        val empty = computeHistoryStats(listOf(older), HistoryPeriod.WEEK, now, zone)
        assertEquals(HistoryStats(), empty)
        val all = computeHistoryStats(List(5000) { file }, HistoryPeriod.ALL, now, zone)
        assertEquals(5_000, all.localPlays)
        assertEquals(0, all.yandexPlays + all.vkPlays)
        assertEquals(150_000_000L, all.bestDayMs)
        assertEquals(1, all.distinctTracks)
    }

    @Test fun sevenDatesEvenAcrossDaylightSavingChange() {
        val paris = ZoneId.of("Europe/Paris")
        val end = LocalDate.of(2026, 3, 30).atTime(12, 0).atZone(paris)
        val rows = List(8) { day ->
            row(Source.LOCAL, 0, 60_000).copy(playedAtMs = end.minusDays(day.toLong()).toInstant().toEpochMilli())
        }
        val stats = computeHistoryStats(rows, HistoryPeriod.WEEK, end.toInstant().toEpochMilli(), paris)
        assertEquals(7, stats.activeDays)
        assertEquals(7, stats.totalPlays)
        assertEquals(end.toLocalDate(), stats.bestDate)
    }

    private val ya = Track(Source.YANDEX, "12", "A", "Sample", 90_000)
    private val vk = Track(Source.VK, "7_21", "A", "Sample", 90_000)
    private val file = Track(Source.LOCAL, "3", "A", "Sample", 90_000)

    @Test fun sameServiceKeepsSeedAndAskDoesNotAutoSelect() = runBlocking {
        assertEquals(TrackWaveSource.SAME, AppSettings().trackWaveSource)
        assertEquals(TrackWaveSource.SAME, TrackWaveSource.read(null))
        assertEquals(TrackWaveSource.SAME, TrackWaveSource.read("unknown"))
        for (choice in TrackWaveSource.entries) assertEquals(choice, TrackWaveSource.read(choice.name))
        assertSame(ya, TrackWaveSource.SAME.resolve(ya) { _, _ -> error("no lookup") })
        assertSame(vk, TrackWaveSource.VK.resolve(vk) { _, _ -> error("no lookup") })
        assertNull(TrackWaveSource.ASK.resolve(vk) { _, _ -> error("must ask") })
    }

    @Test fun explicitChoiceNeverFallsBackWhenNoMatch() = runBlocking {
        val calls = mutableListOf<Source>()
        assertNull(TrackWaveSource.VK.resolve(ya) { _, target -> calls.add(target); null })
        assertEquals(listOf(Source.VK), calls)
        assertNull(TrackWaveSource.YANDEX.resolve(vk) { _, _ -> vk })
        assertSame(ya, TrackWaveSource.YANDEX.resolve(vk) { _, _ -> ya })
        calls.clear()
        assertSame(vk, TrackWaveSource.SAME.resolve(file) { _, target ->
            calls.add(target)
            vk.takeIf { target == Source.VK }
        })
        assertEquals(listOf(Source.YANDEX, Source.VK), calls)
        assertSame(vk, TrackWaveSource.VK.resolve(file) { _, target -> assertEquals(Source.VK, target); vk })
    }

    @Test fun vkStationUsesMatchedIdWithoutReportingYandexSeed() = runBlocking {
        var feedbackCount = 0
        val ids = mutableListOf<String>()
        val engine = WaveEngine(
            connectedServices = { setOf(Source.YANDEX, Source.VK) },
            fetchYandex = { error("not Yandex") }, fetchVk = { error("not general radio") },
            sendYandexFeedback = { _, _, _ -> feedbackCount++ },
            fetchVkTrackWave = { id, _ -> ids.add(id); listOf(vk.copy(id = "7_22")) }
        )
        val seed = checkNotNull(TrackWaveSource.VK.resolve(ya) { _, _ -> vk })
        assertEquals("7_22", engine.startTrackWave(seed).single().id)
        engine.onTrackTransition("yandex/12", false)
        assertEquals(WaveMode.VK, engine.status.mode)
        assertEquals(listOf("7_21"), ids)
        assertEquals(0, feedbackCount)
    }
}
