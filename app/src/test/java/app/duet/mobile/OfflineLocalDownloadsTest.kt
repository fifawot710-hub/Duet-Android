package app.duet.mobile

import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.LibraryOwner
import app.duet.mobile.database.LocalFolderRow
import app.duet.mobile.database.LocalTrackRow
import app.duet.mobile.database.PersistedQueueItem
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.database.QueueSnapshot
import app.duet.mobile.downloads.DuetStorage
import app.duet.mobile.downloads.VkHlsDownloader
import app.duet.mobile.local.LocalFolderMode
import app.duet.mobile.local.extractDisplayFolderName
import app.duet.mobile.local.filterLocalTracksForMode
import app.duet.mobile.local.isAudioFileName
import app.duet.mobile.local.isDuetDownloadsPath
import app.duet.mobile.local.localTrackIdForUri
import app.duet.mobile.local.parseFilenameMetadata
import app.duet.mobile.local.repairCyrillicMojibake
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.lyrics.LyricsSource
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.lyrics.parseLrc
import app.duet.mobile.playback.HistoryPeriod
import app.duet.mobile.playback.HistoryTracker
import app.duet.mobile.playback.computeHistoryStats
import app.duet.mobile.playback.computeNormalizationGainDb
import app.duet.mobile.queue.filterSnapshotForOwners
import app.duet.mobile.queue.itemService
import app.duet.mobile.queue.localId
import app.duet.mobile.queue.playlist
import app.duet.mobile.settings.AppSettings
import app.duet.mobile.settings.effectiveOfflineMode
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineLocalDownloadsTest {

    // ---- 1. VK AES-128 HLS playlist parsing, decryption & streaming MPEG-TS demuxer ----

    @Test fun vkHlsPlaylistParsesMixedEncryptionRelativeUrlsAndExplicitIv() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-KEY:METHOD=AES-128,URI="key.pub"
            #EXTINF:6.0,
            seg-10.ts
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:6.0,
            seg-11.ts
            #EXT-X-KEY:METHOD=AES-128,URI="/keys/k2.pub",IV=0x0000000000000000000000000000002a
            #EXTINF:5.5,
            https://cdn.example.invalid/audio/seg-12.ts
        """.trimIndent()

        val segs = VkHlsDownloader.parsePlaylist(m3u8, "https://cdn.example.invalid/tracks/index.m3u8")
        assertEquals(3, segs.size)

        assertEquals("https://cdn.example.invalid/tracks/seg-10.ts", segs[0].url)
        assertEquals("https://cdn.example.invalid/tracks/key.pub", segs[0].keyUrl)
        assertEquals(10L, segs[0].sequence)
        assertNull(segs[0].explicitIv)

        assertEquals("https://cdn.example.invalid/tracks/seg-11.ts", segs[1].url)
        assertNull(segs[1].keyUrl)
        assertEquals(11L, segs[1].sequence)

        assertEquals("https://cdn.example.invalid/audio/seg-12.ts", segs[2].url)
        assertEquals("https://cdn.example.invalid/keys/k2.pub", segs[2].keyUrl)
        assertEquals(12L, segs[2].sequence)
        assertNotNull(segs[2].explicitIv)
        assertEquals(0x2a.toByte(), segs[2].explicitIv!![15])
    }

    @Test fun vkHlsAes128DecryptionRoundTripSequenceAndExplicitIv() {
        val key = ByteArray(16) { (it + 1).toByte() }
        val plain = "Synthetic MPEG-TS audio payload bytes 0123456789".toByteArray(Charsets.UTF_8)

        val ivSeq = VkHlsDownloader.sequenceIv(42L)
        val encCipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        encCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivSeq))
        val encrypted = encCipher.doFinal(plain)

        val decrypted = VkHlsDownloader.decryptSegment(encrypted, key, sequence = 42L)
        assertArrayEquals(plain, decrypted)

        val explicitIv = VkHlsDownloader.parseHexIv("00112233445566778899aabbccddeeff")
        encCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(explicitIv))
        val encryptedExplicit = encCipher.doFinal(plain)
        val decryptedExplicit = VkHlsDownloader.decryptSegment(encryptedExplicit, key, sequence = 0L, explicitIv = explicitIv)
        assertArrayEquals(plain, decryptedExplicit)
    }

    @Test fun streamingTsDemuxerExtractsMp3AndAacAcrossRaggedChunks() {
        fun buildSyntheticTs(streamType: Int, audioPayload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            // Packet 1: PAT (PID 0) -> PMT on PID 0x100
            val pat = ByteArray(188) { 0xFF.toByte() }
            pat[0] = 0x47
            pat[1] = 0x40 // payload_unit_start = 1, PID = 0
            pat[2] = 0x00
            pat[3] = 0x10 // payload only
            pat[4] = 0x00 // pointer_field = 0
            // Section starts at index 5: bytes 10 & 11 of section = PMT PID (0x100)
            pat[5 + 10] = 0xE1.toByte() // upper 5 bits = 0x01
            pat[5 + 11] = 0x00
            out.write(pat)

            // Packet 2: PMT (PID 0x100) -> Audio PID 0x101 with given streamType
            val pmt = ByteArray(188) { 0xFF.toByte() }
            pmt[0] = 0x47
            pmt[1] = 0x41 // unitStart=1, PID high = 0x01
            pmt[2] = 0x00 // PID low = 0x00 -> 0x100
            pmt[3] = 0x10
            pmt[4] = 0x00 // pointer
            val sec = 5
            pmt[sec + 0] = 0x02 // table_id PMT
            pmt[sec + 1] = 0xB0.toByte()
            pmt[sec + 2] = 0x12 // section length = 18 (end = sec + 3 + 18 - 4 = sec + 17)
            pmt[sec + 10] = 0xF0.toByte()
            pmt[sec + 11] = 0x00 // program_info_length = 0
            pmt[sec + 12] = streamType.toByte()
            pmt[sec + 13] = 0xE1.toByte()
            pmt[sec + 14] = 0x01 // audio PID = 0x101
            pmt[sec + 15] = 0xF0.toByte()
            pmt[sec + 16] = 0x00 // es_info_length = 0
            out.write(pmt)

            // Packet 3: Audio PES (PID 0x101)
            val audio = ByteArray(188) { 0x00 }
            audio[0] = 0x47
            audio[1] = 0x41 // unitStart=1, PID 0x101
            audio[2] = 0x01
            audio[3] = 0x10
            // Minimal PES header (9 bytes + 0 optional) at offset 4
            audio[4] = 0x00
            audio[5] = 0x00
            audio[6] = 0x01
            audio[7] = 0xC0.toByte()
            audio[12] = 0x00 // header data length = 0
            System.arraycopy(audioPayload, 0, audio, 13, audioPayload.size)
            out.write(audio)
            return out.toByteArray()
        }

        val mp3Frames = ByteArray(175) { (0xA0 + (it % 16)).toByte() }
        val tsMp3 = byteArrayOf(0x00, 0x11, 0x22) + buildSyntheticTs(0x03, mp3Frames) // leading garbage for 0x47 resync
        val mp3Out = ByteArrayOutputStream()
        val mp3Demux = VkHlsDownloader.StreamingTsDemuxer(mp3Out)
        // Feed in tiny ragged 37-byte chunks to prove carry buffer works across packet boundaries.
        var pos = 0
        while (pos < tsMp3.size) {
            val end = minOf(pos + 37, tsMp3.size)
            mp3Demux.feed(tsMp3.copyOfRange(pos, end))
            pos = end
        }
        val mp3Res = mp3Demux.finish()
        assertEquals("mp3", mp3Res.extension)
        assertEquals(mp3Frames.size.toLong(), mp3Res.bytesWritten)
        assertArrayEquals(mp3Frames, mp3Out.toByteArray())

        val aacFrames = ByteArray(175) { (0x50 + (it % 16)).toByte() }
        val tsAac = buildSyntheticTs(0x0F, aacFrames)
        val aacOut = ByteArrayOutputStream()
        val aacDemux = VkHlsDownloader.StreamingTsDemuxer(aacOut)
        aacDemux.feed(tsAac)
        val aacRes = aacDemux.finish()
        assertEquals("aac", aacRes.extension)
        assertArrayEquals(aacFrames, aacOut.toByteArray())
    }

    // ---- 2. Storage naming & Duet folder duplicate protection ----

    @Test fun downloadFileNamingSanitizesTraversalAndSpecialChars() {
        val name = DuetStorage.buildDownloadFileName("../Artist:Name?", "Title/With*Bad<>Chars", "-10_42", "MP3")
        assertFalse(name.contains(".."))
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
        assertFalse(name.contains(':'))
        assertTrue(name.endsWith("[-10_42].mp3"))
    }

    @Test fun duetDownloadsPathDetectorSkipsOwnFolderWithoutFalsePositives() {
        assertTrue(isDuetDownloadsPath("primary:Music/Duet"))
        assertTrue(isDuetDownloadsPath("primary:Music/Duet/VK"))
        assertTrue(isDuetDownloadsPath("content://com.android.externalstorage.documents/tree/primary%3AMusic%2FDuet"))
        assertTrue(isDuetDownloadsPath("/storage/emulated/0/Music/Duet/Yandex"))
        assertFalse(isDuetDownloadsPath("primary:Music/Rare"))
        assertFalse(isDuetDownloadsPath("primary:Music/DuetArchive"))
    }

    @Test fun offlineCoverUriNormalizationHandlesLegacySingleSlashAndCanonicalFileUris() {
        val legacy = "file:/data/user/0/app.duet.mobile/files/offline_covers/abc123.img"
        val canonical = "file:///data/user/0/app.duet.mobile/files/offline_covers/abc123.img"

        assertEquals(canonical, DuetStorage.normalizeFileUri(legacy))
        assertEquals(canonical, DuetStorage.normalizeFileUri(canonical))
        assertEquals(
            "/data/user/0/app.duet.mobile/files/offline_covers/abc123.img",
            DuetStorage.filePathFromFileUri(legacy)
        )
        assertEquals(
            "/data/user/0/app.duet.mobile/files/offline_covers/abc123.img",
            DuetStorage.filePathFromFileUri(canonical)
        )
        assertTrue(CoverCache.isSupportedCoverUri(legacy))
        assertTrue(CoverCache.isSupportedCoverUri(canonical))
        assertTrue(CoverCache.isSupportedCoverUri("https://avatars.yandex.net/cover.jpg"))
        assertTrue(CoverCache.isSupportedCoverUri("localart://content://media/1"))
        assertFalse(CoverCache.isSupportedCoverUri("http://insecure.example/cover.jpg"))
        assertFalse(CoverCache.isSupportedCoverUri(""))
    }

    // ---- 3. Local folder modes, filename parsing & CP1251 mojibake repair ----

    @Test fun repairCyrillicMojibakeFixesWin1251AndLeavesValidTextUntouched() {
        val win1251 = Charset.forName("windows-1251")
        val corrupted = String("Егор Летов".toByteArray(win1251), Charsets.ISO_8859_1)
        assertEquals("Егор Летов", repairCyrillicMojibake(corrupted))
        assertEquals("Всё идёт по плану", repairCyrillicMojibake("Всё идёт по плану"))
        assertEquals("Radiohead - Creep", repairCyrillicMojibake("Radiohead - Creep"))
        assertEquals("Rammstein — Über", repairCyrillicMojibake("Rammstein — Über"))
    }

    @Test fun filenameMetadataParserStripsTrackNumbersAndSplitsArtistTitle() {
        assertEquals("Егор Летов" to "Всё идёт по плану", parseFilenameMetadata("01. Егор Летов - Всё идёт по плану.mp3"))
        assertEquals("Nirvana" to "Smells Like Teen Spirit", parseFilenameMetadata("02_Nirvana_-_Smells_Like_Teen_Spirit.flac"))
        assertEquals("" to "Acoustic Demo", parseFilenameMetadata("Acoustic Demo.ogg"))
        assertTrue(isAudioFileName("track.FLAC"))
        assertFalse(isAudioFileName("cover.jpg"))
        assertEquals("Редкое", extractDisplayFolderName("content://auth/tree/primary%3AMusic%2F%D0%A0%D0%B5%D0%B4%D0%BA%D0%BE%D0%B5"))
    }

    @Test fun localFolderModeFiltersAlwaysVsOfflineOnlyCorrectly() {
        val alwaysFolder = LocalFolderRow("tree://rare", "Редкое", LocalFolderMode.ALWAYS_IN_LIBRARY.name)
        val offlineFolder = LocalFolderRow("tree://train", "В поезд", LocalFolderMode.OFFLINE_ONLY.name)
        val tracks = listOf(
            LocalTrackRow("a1", alwaysFolder.treeUri, "uri://a1", "a1.mp3", "Rare 1", "Band", durationMs = 180_000L),
            LocalTrackRow("b1", offlineFolder.treeUri, "uri://b1", "b1.mp3", "Train 1", "Band", durationMs = 200_000L),
            LocalTrackRow("b2", offlineFolder.treeUri, "uri://b2", "b2.mp3", "Train 2", "Band", durationMs = 210_000L)
        )

        val onlineVisible = filterLocalTracksForMode(tracks, listOf(alwaysFolder, offlineFolder), offlineActive = false)
        assertEquals(listOf("a1"), onlineVisible.map { it.id })

        val offlineVisible = filterLocalTracksForMode(tracks, listOf(alwaysFolder, offlineFolder), offlineActive = true)
        assertEquals(listOf("a1", "b1", "b2"), offlineVisible.map { it.id })
    }

    // ---- 4. Offline mode policy (auto-offline OFF by default!) ----

    @Test fun effectiveOfflineModeDefaultsKeepAppTryingNetworkWhenOffline() {
        val defaults = AppSettings()
        assertFalse(defaults.offlineMode)
        assertFalse(defaults.autoOfflineOnNoNetwork)
        assertTrue(defaults.downloadWifiOnly)
        assertTrue(defaults.preferDownloadedAudio)

        // Default: autoOfflineOnNoNetwork=false -> stays online even if network drops
        assertFalse(effectiveOfflineMode(manualOffline = false, autoOfflineOnNoNetwork = false, isOnline = false))
        // Opt-in auto-offline switches automatically when network drops, and returns when online
        assertTrue(effectiveOfflineMode(manualOffline = false, autoOfflineOnNoNetwork = true, isOnline = false))
        assertFalse(effectiveOfflineMode(manualOffline = false, autoOfflineOnNoNetwork = true, isOnline = true))
        // Manual offline overrides everything
        assertTrue(effectiveOfflineMode(manualOffline = true, autoOfflineOnNoNetwork = false, isOnline = true))
    }

    // ---- 5. Airplane-mode queue persistence & playback planning ----

    @Test fun airplaneModeSnapshotKeepsLocalAndDownloadedTracksWithoutVerifiedOwners() {
        val localId = localTrackIdForUri("content://tree/rare/track1.mp3")
        assertEquals(localId, localId("local/$localId"))
        assertEquals(Source.LOCAL, itemService("local/$localId"))

        val ownerYa = requireNotNull(LibraryOwner.from(Source.YANDEX, "ya-user"))
        val ownerVk = requireNotNull(LibraryOwner.from(Source.VK, "vk-user"))
        val snapshot = QueueSnapshot(
            items = listOf(
                PersistedQueueItem("local/$localId", "Редкий трек", "Локальный", 180_000L),
                PersistedQueueItem("vk/-10_1", "Скачанный VK", "Артист", 200_000L),
                PersistedQueueItem("yandex/999", "Нескачанный Яндекс", "Артист", 210_000L)
            ),
            currentIndex = 1,
            positionMs = 45_000L,
            yandexOwner = ownerYa.key,
            vkOwner = ownerVk.key
        )

        // Cold boot in airplane mode: verifiedOwners is empty, only vk/-10_1 is downloaded on disk.
        val offlineBoot = filterSnapshotForOwners(
            snapshot = snapshot,
            verifiedOwners = emptyMap(),
            isOfflineAvailable = { key -> key == "vk/-10_1" }
        )
        val restored = requireNotNull(offlineBoot.snapshot)
        assertEquals(listOf("local/$localId", "vk/-10_1"), restored.items.map { it.key })
        assertEquals(1, restored.currentIndex)
        assertEquals(45_000L, restored.positionMs)
        assertTrue(Source.YANDEX in offlineBoot.waitingServices)

        // Account switched to a different VK user: downloaded VK track from old user is pruned, LOCAL survives.
        val otherVk = requireNotNull(LibraryOwner.from(Source.VK, "other-vk"))
        val switched = filterSnapshotForOwners(
            snapshot = snapshot,
            verifiedOwners = mapOf(Source.VK to otherVk),
            isOfflineAvailable = { key -> key == "vk/-10_1" }
        )
        assertEquals(listOf("local/$localId"), switched.snapshot?.items?.map { it.key })
        assertTrue(Source.VK in switched.mismatchedServices)
    }

    @Test fun playlistIncludesLocalAndDownloadedTracksWhenServicesDisconnected() {
        val localTrack = Track(Source.LOCAL, "abcd1234", "Редкий", "Артист", 180_000L)
        val downloadedVk = Track(Source.VK, "-10_1", "Скачан", "Артист", 190_000L)
        val uncachedYa = Track(Source.YANDEX, "555", "В облаке", "Артист", 200_000L)

        val plan = playlist(
            visible = listOf(localTrack, downloadedVk, uncachedYa),
            selected = downloadedVk,
            connected = emptySet(),
            offlineReadyKeys = setOf(downloadedVk.key)
        )
        assertNotNull(plan)
        assertEquals(listOf("local/abcd1234", "vk/-10_1"), plan!!.items.map { it.key })
        assertEquals(1, plan.start)
    }

    // ---- 6. History, audio loudness & offline lyrics for local tracks ----

    @Test fun historyAndAudioMathSupportLocalTracks() {
        assertEquals(0f, computeNormalizationGainDb(Source.LOCAL, -14f, null, 3f, allowBoost = true), 0.001f)
        val tracked = HistoryTracker.fromMedia("local/abcd1234", "Редкий", "Артист", 180_000L, null, "LIBRARY", null)
        assertNotNull(tracked)
        assertEquals(Source.LOCAL, tracked!!.service)

        val stats = computeHistoryStats(
            rows = listOf(
                PlayHistoryRow(1, "local/abcd1234", Source.LOCAL.name, "abcd1234", "Редкий", "Артист", 180_000L, 120_000L, null, 10_000L),
                PlayHistoryRow(2, "yandex/1", Source.YANDEX.name, "1", "Я", "Артист", 180_000L, 60_000L, null, 11_000L)
            ),
            period = HistoryPeriod.ALL,
            nowMs = 20_000L
        )
        assertEquals(2, stats.totalPlays)
        assertEquals(1, stats.localPlays)
        assertEquals(1, stats.yandexPlays)
        assertEquals(3, stats.totalMinutes)
    }

    @Test fun lyricsRepositoryUsesOfflineSavedLyricsAndLocalSidecarLrcWithoutNetwork() = runBlocking {
        var lrclibCalls = 0
        val sidecar = "[00:05.00]Локальная строка"
        val repo = LyricsRepository(
            fetchYandexLyrics = { null },
            fetchVkLyrics = { null },
            findYandexTwinId = { null },
            fetchLrclib = { _, _, _ ->
                lrclibCalls++
                TrackLyrics(text = "Remote", lines = emptyList(), source = LyricsSource.LRCLIB)
            },
            isYandexConnected = { false },
            isVkConnected = { false },
            readOfflineLyrics = { key ->
                if (key == "VK:-10_1") TrackLyrics(text = "", lines = parseLrc("[00:01.00]Из оффлайна"), source = LyricsSource.YANDEX)
                else null
            },
            readLocalSidecarLrc = { id ->
                if (id == "loc1") TrackLyrics(text = sidecar, lines = parseLrc(sidecar), source = LyricsSource.LOCAL) else null
            },
            isOfflineMode = { true }
        )

        val vkOffline = repo.load(Track(Source.VK, "-10_1", "Песня", "Артист", 180_000L))
        assertNotNull(vkOffline)
        assertEquals("Из оффлайна", vkOffline!!.lines.single().text)

        val localLrc = repo.load(Track(Source.LOCAL, "loc1", "Локальная", "Артист", 180_000L))
        assertNotNull(localLrc)
        assertEquals("Локальная строка", localLrc!!.lines.single().text)

        // In offline mode, missing lyrics must NOT touch network LRCLIB.
        val localNoLrc = repo.load(Track(Source.LOCAL, "loc2", "Без текста", "Артист", 180_000L))
        assertNull(localNoLrc)
        assertEquals(0, lrclibCalls)
    }
}
