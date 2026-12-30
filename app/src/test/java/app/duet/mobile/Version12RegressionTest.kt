package app.duet.mobile

import app.duet.mobile.core.*
import app.duet.mobile.downloads.DuetStorage
import app.duet.mobile.downloads.VkHlsDownloader
import app.duet.mobile.settings.*
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.vk.VkAudioPage
import app.duet.mobile.sources.vk.loadVkCollection
import app.duet.mobile.sources.yandex.validMediaDescriptor
import app.duet.mobile.ui.restoreRoute
import app.duet.mobile.ui.toRoute
import app.duet.mobile.lyrics.LyricsRepository
import kotlinx.coroutines.runBlocking
import app.duet.mobile.database.DownloadedTrackRow
import app.duet.mobile.downloads.DownloadIndex
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.playback.HistoryTracker
import app.duet.mobile.playback.StreamCatalog
import app.duet.mobile.playback.TrackedPlayback
import app.duet.mobile.queue.streamSource
import app.duet.mobile.queue.favoritePlayback
import app.duet.mobile.updates.*
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class Version12RegressionTest : app.duet.mobile.LocalizedTest() {
    @Test fun mixedOfflineQueueResolvesOnlyFromTheDeviceIndex() {
        val tracks = listOf(
            Track(Source.LOCAL, "abc", "Test", "A", 120000),
            Track(Source.YANDEX, "42", "Test", "B", 120000),
            Track(Source.VK, "-2_43", "Test", "C", 120000)
        )
        val files = mapOf(
            "local/abc" to "content://example.documents/tree/root/document/test%20file",
            "yandex/42" to "file:///test/audio.mp3",
            "vk/-2_43" to "content://media/external/audio/media/9"
        )
        val catalog = StreamCatalog(deviceUri = files::get) { error("Offline: no network call expected") }
        val actual = tracks.map { catalog.onOpen(it.streamSource().address) }
        assertEquals(files.values.toList(), actual)
    }

    @Test fun networkCannotReturnAnAddressOnThePhone() {
        for (uri in listOf("content://example/file", "file:///test/audio", "http://example.org/song")) {
            assertThrows(IOException::class.java) {
                StreamCatalog { uri }.onOpen("duet://yandex/42")
            }
        }
        for (uri in listOf("file:relative", "file://example/abc", "content:/test", "https://example.org/")) {
            assertThrows(IOException::class.java) {
                StreamCatalog(deviceUri = { uri }) { error("Unexpected network call") }.onOpen("duet://local/abc")
            }
        }
    }

    @Test fun deviceLookupWinsEvenAfterPrefetchAndNetworkFailureUsesSavedCopy() {
        var local: String? = null
        val file = "content://test/42"
        val catalog = StreamCatalog(deviceUri = { local }) { "https://example.org/song" }
        assertTrue(catalog.prefetch("yandex/42"))
        local = file
        assertEquals(file, catalog.onOpen("duet://yandex/42"))
        val failed = StreamCatalog(fallbackDeviceUri = { file }) { throw IOException() }
        assertEquals(file, failed.onOpen("duet://vk/1_2"))
    }

    @Test fun pauseResumeAndRepeatAreSeparatePlaysNotSeparatePauses() {
        var now = 0L
        val rows = linkedMapOf<Long, Long>()
        val tracker = HistoryTracker(
            { true }, { assertNull(rows.put(it.id, it.listenedMs)) }, { now }, { now },
            onProgress = { id, ms -> assertNotNull(rows.put(id, ms)) }
        )
        val item = TrackedPlayback("local/abc", Source.LOCAL, "abc", "Test", "A", 120000, null, "LIBRARY")
        fun listen(seconds: Int) = repeat(seconds / 5) { now += 5000; tracker.onHeartbeat() }
        tracker.onTrackChanged(item)
        tracker.onPlayingChanged(true)
        listen(40)
        tracker.onPlayingChanged(false)
        assertEquals(listOf(40000L), rows.values.toList())
        now += 600000L
        tracker.onPlayingChanged(true)
        tracker.onTrackChanged(item.copy(title = "Updated"))
        listen(80)
        tracker.onTrackRestarted()
        tracker.onTrackChanged(item)
        listen(60)
        tracker.flushCurrent() // UI closed; service still playing
        listen(60)
        tracker.onPlayingChanged(false)
        tracker.flushCurrent()
        assertEquals(listOf(120000L, 120000L), rows.values.toList())
    }

    @Test fun progressUpdatesShareTheWholeIndex() {
        val rows = List(3400) { i ->
            DownloadedTrackRow("LOCAL:$i", "local/$i", "LOCAL", "$i", "Test", "A", 100000L, status = "DONE")
        }
        val start = DownloadsSnapshot(DownloadIndex(rows))
        val next = start.copy(progressByTrackKey = mapOf("test" to 0.5f))
        assertSame(start.byTrackKey, next.byTrackKey)
        assertSame(start.doneTrackKeys, next.doneTrackKeys)
        assertSame(start.doneItems, next.doneItems)
        assertEquals(3400, next.doneCount)
    }

    @Test fun rejectUnexpectedPackageSignerVersionOrDowngrade() {
        val installed = ApkIdentity("app.example", 10, "1.1", setOf("test-signer"))
        val good = installed.copy(code = 11, version = "1.2")
        assertTrue(acceptableUpdate(installed, good, "1.2"))
        for (bad in listOf(good.copy(packageName = "other"), good.copy(code = 10), good.copy(code = 9),
            good.copy(signers = emptySet()), good.copy(signers = setOf("another")), good.copy(version = "2.0"))) {
            assertFalse(acceptableUpdate(installed, bad, "1.2"))
        }
    }

    @Test fun requireExactReleaseAsset() {
        val name = "DuetAndroid-1.2-release.apk"
        val url = "https://github.com/fifawot710-hub/Duet-Android/releases/download/v1.2/$name"
        assertTrue(isOfficialAsset("v1.2", name, url))
        assertFalse(isOfficialAsset("v1.3", name, url))
        assertFalse(isOfficialAsset("v1.2", name, url.replace("Duet-Android", "other")))
        assertFalse(isOfficialAsset("v1.2", name.replace("release", "debug"), url))
        assertFalse(isTrustedGitHubApkUrl("https://fake.githubusercontent.com/test"))
    }

    @Test fun rejectChangedAndTruncatedFilesAndMissingDigest() {
        val file = Files.createTempFile("duet-test", ".bin").toFile()
        try {
            val digest = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            file.writeText("abc")
            assertTrue(matchesAsset(file, 3, digest))
            assertFalse(matchesAsset(file, 4, digest))
            assertFalse(matchesAsset(file, 3, null))
            file.writeText("abd")
            assertFalse(matchesAsset(file, 3, digest))
        } finally {
            file.delete()
        }
    }

    @Test fun wifiIsTransportNotBillingStatus() {
        assertTrue(networkStatus(true, true, false).isWifi)
        assertFalse(networkStatus(true, false, false).isWifi)
        assertFalse(networkStatus(true, false, true).isWifi)
        assertFalse(networkStatus(true, true, true).isWifi)
        assertFalse(networkStatus(false, true, false).isWifi)
    }

    @Test fun bodyLimitsUseActualBytesAndRejectTruncation() {
        val data = ByteArray(17001) { it.toByte() }
        assertArrayEquals(data, data.inputStream().readBounded(data.size))
        assertThrows(IOException::class.java) { data.inputStream().readBounded(17000) }
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            data.inputStream().readBounded(data.size) { true }
        }
        requireCompleteBody(-1, 50)
        requireCompleteBody(100, 100)
        for (size in listOf(0L, 98L, 99L, 101L)) {
            assertThrows(IOException::class.java) { requireCompleteBody(100, size) }
        }
        assertThrows(IOException::class.java) { requireCompleteBody(-1, 0) }
    }

    @Test fun audioRenditionUsesRedirectBaseAndRejectsMasterLoop() {
        val master = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,URI=\"audio/list.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=400\nvideo.m3u8"
        val start = "https://example.invalid/start"
        val result = VkHlsDownloader.resolvePlaylist(start) { url ->
            if (url == start) master to "https://example.invalid/dir/master.m3u8"
            else {
                assertEquals("https://example.invalid/dir/audio/list.m3u8", url)
                "#EXTM3U\n#EXTINF:4,\npart.ts\n#EXT-X-ENDLIST" to url
            }
        }
        assertEquals("https://example.invalid/dir/audio/part.ts", result.single().url)
        assertThrows(IOException::class.java) {
            VkHlsDownloader.resolvePlaylist(start) { "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=400\nstart" to it }
        }
    }

    @Test fun transientFailureRetriesButInvalidResponseDoesNot() {
        var calls = 0
        val result = VkHlsDownloader.retrySegment({ false }) {
            if (++calls == 1) throw java.net.SocketTimeoutException()
            42
        }
        assertEquals(42, result)
        assertEquals(2, calls)
        assertThrows(IOException::class.java) {
            VkHlsDownloader.retrySegment<Unit>({ false }) { calls++; throw IOException("invalid") }
        }
        assertEquals(3, calls)
    }

    @Test fun filenameKeepsUnicodeBoundariesAndByteLimit() {
        assertEquals("x", DuetStorage.sanitizeFileSegment("x🎵", "fallback", 2))
        val name = DuetStorage.buildDownloadFileName("🎵".repeat(80), "Я".repeat(90), "-11_42", "mp3")
        assertTrue(name.toByteArray().size <= 224)
        assertTrue(name.endsWith("[-11_42].mp3"))
        assertEquals(name, String(name.toByteArray()))
    }

    @Test fun eqEditsUseLastCommittedBands() {
        val first = editEqBand(EqPreset.BASS, null, 2, 1.4f)
        val second = editEqBand(EqPreset.CUSTOM, first, 3, -2f)
        assertEquals(listOf(5.5f, 3f, 1.5f, -2f, 1.5f), decodeEqBands(second))
    }

    @Test fun routesRestoreDetailsWithoutTransientUrls() {
        val cases = listOf(
            CollectionDetail.Playlist(PlaylistItem(Source.LOCAL, "8", "Mix", trackCount = 100, isLocalDuetPlaylist = true)),
            CollectionDetail.Album(AlbumItem(Source.YANDEX, "5", "Album", "A", 2024)),
            CollectionDetail.Artist(ArtistItem(Source.VK, "7", "Artist"))
        )
        for (detail in cases) assertEquals(detail, restoreRoute(detail.toRoute()))
        assertNull(restoreRoute(listOf("album")))
        assertNull(restoreRoute(listOf("artist", "bad", "1", "abc")))
    }

    @Test fun collectionOverTwoThousandUsesRawOffsets() = runBlocking {
        val offsets = mutableListOf<Int>()
        val tracks = loadVkCollection { start ->
            offsets.add(start)
            val count = minOf(200, 2011 - start)
            VkAudioPage(List(count) { Track(Source.VK, "1_${start + it}", "T", "A", 12000) }
                .filterNot { it.id == "1_5" }, 2011, count)
        }
        assertEquals((0..2000 step 200).toList(), offsets)
        assertEquals(2010, tracks.size)
        assertEquals("1_2010", tracks.last().id)
    }

    @Test fun stalledPageDoesNotLoopOrPretendCompletion() {
        var calls = 0
        assertThrows(IOException::class.java) {
            runBlocking {
                loadVkCollection {
                    calls++
                    VkAudioPage(listOf(Track(Source.VK, "1_1", "T", "A", 12000)), 700, 200)
                }
            }
        }
        assertEquals(2, calls)
    }

    @Test fun mediaFieldsCannotChangeAuthorityOrInsertQuery() {
        assertTrue(validMediaDescriptor("cache.yandex.net", "/path", "12"))
        assertFalse(validMediaDescriptor("cache.yandex.net.invalid", "/path", "12"))
        assertFalse(validMediaDescriptor("other@cache.yandex.net", "/path", "12"))
        assertFalse(validMediaDescriptor("cache.yandex.net", "/%2e%2e/path", "12"))
        assertFalse(validMediaDescriptor("cache.yandex.net", "/path?x", "12"))
        assertFalse(validMediaDescriptor("cache.yandex.net", "/path", "12/"))
    }

    @Test fun expiredLyricsSessionIsNotCachedAsAbsence() {
        var calls = 0
        val repo = LyricsRepository(
            fetchYandexLyrics = { calls++; throw SessionExpiredError(Source.YANDEX) },
            fetchVkLyrics = { null }, findYandexTwinId = { null }, fetchLrclib = { _, _, _ -> null },
            isYandexConnected = { true }, isVkConnected = { false }
        )
        repeat(2) {
            assertThrows(SessionExpiredError::class.java) {
                runBlocking { repo.load(Track(Source.YANDEX, "1", "T", "A", 60000)) }
            }
        }
        assertEquals(2, calls)
    }

    @Test fun prereleaseDoesNotEqualStable() {
        assertTrue(compareVersions("1.2beta", "1.2") < 0)
        assertTrue(compareVersions("1.2", "1.2-rc1") > 0)
        assertEquals(0, compareVersions("v1.2-local", "1.2"))
    }

    @Test fun favoritesSearchOnlySelectsStartInCompleteQueue() {
        val songs = List(3400) { i ->
            val title = if (i in setOf(35, 485, 891)) "Главная $i" else "Тема $i"
            Track(Source.YANDEX, "${i + 1}", title, "Artist $i", 60000L, available = i != 20)
        }
        val order = favoriteOrder(songs, null, LibrarySort.ADDED_DESC, emptySet(), true,
            DuplicatePriority.YANDEX_FIRST).tracks
        val matches = order.matching(null, "глав")
        assertEquals(3, matches.size)
        val plan = requireNotNull(favoritePlayback(order, matches[1], setOf(Source.YANDEX), emptySet(), false))
        assertEquals(3399, plan.items.size)
        assertEquals(484, plan.start)
        assertEquals("yandex/486", plan.items[plan.start].key)
        assertEquals("yandex/487", plan.items[plan.start + 1].key)
        assertEquals("yandex/3400", plan.items.last().key)
    }

    @Test fun favoritesKeepSortingServiceAndOfflineRestrictions() {
        val one = Track(Source.VK, "-1_1", "А", "A", 60000)
        val two = one.copy(id = "-1_2", title = "Б")
        val third = one.copy(id = "-1_3", title = "В")
        val local = one.copy(source = Source.LOCAL, id = "test")
        val saved = setOf(one.key, third.key)
        val order = favoriteOrder(listOf(third, local, two, one), Source.VK, LibrarySort.TITLE_ASC, saved,
            true, DuplicatePriority.YANDEX_FIRST).tracks
        assertEquals(listOf(one, two, third), order)
        val plan = requireNotNull(favoritePlayback(order, third, setOf(Source.VK), saved, offline = true))
        assertEquals(listOf("vk/-1_1", "vk/-1_3"), plan.items.map { it.key })
        assertEquals(1, plan.start)
        assertNull(favoritePlayback(order, two, setOf(Source.VK), saved, offline = true))
        assertNull(favoritePlayback(order, local, emptySet(), saved, offline = false))
    }

    @Test fun globalSearchAddsOnlyExactSelectedRecordingBeforeFavorites() {
        val one = Track(Source.YANDEX, "5", "Same", "A", 60000L)
        val other = one.copy(id = "6")
        val found = one.copy(id = "7")
        val favorites = listOf(one, other)
        fun play(t: Track) = requireNotNull(favoritePlayback(favorites, t, setOf(Source.YANDEX), emptySet(),
            offline = false, allowOutside = true))
        val newSong = play(found)
        assertEquals(listOf("yandex/7", "yandex/5", "yandex/6"), newSong.items.map { it.key })
        assertEquals(0, newSong.start)
        assertEquals(1, play(other).start)
        assertEquals(2, play(other).items.size)
        assertNull(favoritePlayback(emptyList(), found.copy(available = false), setOf(Source.YANDEX),
            emptySet(), offline = false, allowOutside = true))
    }

    @Test fun autoplayUsesCurrentToggleAtEndAndChecksTailAgain() {
        fun tail(enabled: Boolean = true, offline: Boolean = false, ended: Boolean = true,
                 wantsPlay: Boolean = true, repeat: Boolean = false, sleep: Boolean = false,
                 size: Int = 3, index: Int = 2, id: String = "yandex/7") =
            autoplayTailIfEligible(enabled, offline, ended, wantsPlay, repeat, sleep, size, index, id)
        assertNull(tail(ended = false))
        assertNull(tail(enabled = false))
        val original = requireNotNull(tail())
        assertNull(tail(offline = true))
        assertNull(tail(wantsPlay = false))
        assertNull(tail(repeat = true))
        assertNull(tail(sleep = true))
        assertNull(tail(index = 1))
        assertNull(tail(size = 0, index = -1))
        assertNotEquals(original, tail(id = "vk/-1_1"))
        assertNotEquals(original, tail(size = 4, index = 3))
        assertEquals(original, tail(enabled = true))
    }
}
