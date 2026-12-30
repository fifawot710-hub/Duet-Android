package app.duet.mobile.playback

import app.duet.mobile.core.Source
import app.duet.mobile.settings.EqPreset
import app.duet.mobile.settings.coverCacheLimitHint
import app.duet.mobile.settings.decodeEqBands
import app.duet.mobile.settings.encodeEqBands
import app.duet.mobile.settings.formatDb
import app.duet.mobile.settings.formatSpeed
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PlaybackAudioTest : app.duet.mobile.LocalizedTest() {
    @Test fun normalizationCutsLoudYandexTrackAndRespectsTruePeakHeadroom() {
        // Loud modern track (-7 LUFS, -0.2 dBTP) normalized to -14 LUFS -> -7 dB cut.
        val loudGain = computeNormalizationGainDb(
            service = Source.YANDEX,
            targetLufs = -14f,
            yandexR128 = TrackLoudness(integratedLufs = -7.0f, truePeakDb = -0.2f),
            vkBalanceDb = 0f,
            allowBoost = true
        )
        assertEquals(-7.0f, loudGain, 0.01f)

        // Quiet classical track (-20 LUFS, -4.5 dBTP) normalized to -14 LUFS:
        // desired +6 dB, but truePeak headroom to -1 dBTP limits boost to +3.5 dB (prevents clipping).
        val quietBoost = computeNormalizationGainDb(
            service = Source.YANDEX,
            targetLufs = -14f,
            yandexR128 = TrackLoudness(integratedLufs = -20.0f, truePeakDb = -4.5f),
            vkBalanceDb = 0f,
            allowBoost = true
        )
        assertEquals(3.5f, quietBoost, 0.01f)

        // When boost is not supported, gain clamps at 0 dB.
        val cutOnly = computeNormalizationGainDb(
            service = Source.YANDEX,
            targetLufs = -14f,
            yandexR128 = TrackLoudness(integratedLufs = -20.0f, truePeakDb = -4.5f),
            vkBalanceDb = 0f,
            allowBoost = false
        )
        assertEquals(0f, cutOnly, 0.01f)
    }

    @Test fun vkNormalizationAppliesBaselinePlusUserBalanceOffset() {
        // Target -14 LUFS vs assumed -9 LUFS = -5 dB; +2 dB VK balance -> -3 dB.
        val gain = computeNormalizationGainDb(
            service = Source.VK,
            targetLufs = -14f,
            yandexR128 = null,
            vkBalanceDb = 2.0f,
            allowBoost = true
        )
        assertEquals(-3.0f, gain, 0.01f)
        assertEquals(0.708f, dbToLinearGain(gain), 0.01f)
    }

    @Test fun softFadeMultiplierRampsInAtStartAndOutAtEndWithoutSwallowingShortTracks() {
        // 3-minute track with 4s soft fade:
        assertEquals(0.5f, computeSoftFadeMultiplier(2_000L, 180_000L, 4_000L, fadeInActive = true, hasNextTrack = true), 0.02f)
        // Manual seek / non-auto start does not fade in:
        assertEquals(1.0f, computeSoftFadeMultiplier(2_000L, 180_000L, 4_000L, fadeInActive = false, hasNextTrack = true), 0.01f)
        // Middle of track is full volume:
        assertEquals(1.0f, computeSoftFadeMultiplier(90_000L, 180_000L, 4_000L, fadeInActive = true, hasNextTrack = true), 0.01f)
        // 1s before end with next track -> 0.25 volume:
        assertEquals(0.25f, computeSoftFadeMultiplier(179_000L, 180_000L, 4_000L, fadeInActive = false, hasNextTrack = true), 0.02f)
        // Last track with no next -> does not fade out:
        assertEquals(1.0f, computeSoftFadeMultiplier(179_000L, 180_000L, 4_000L, fadeInActive = false, hasNextTrack = false), 0.01f)
        // Short 6s jingle with 4s fade -> untouched:
        assertEquals(1.0f, computeSoftFadeMultiplier(1_000L, 6_000L, 4_000L, fadeInActive = true, hasNextTrack = true), 0.01f)
    }

    @Test fun loudnessCatalogPersistsAndReloadsR128EntriesAtomically() {
        val dir = Files.createTempDirectory("loudness-catalog-test").toFile()
        try {
            val writer = LoudnessCatalog(dir)
            writer.put("1001", TrackLoudness(-8.3f, -0.4f))
            writer.put("1002", TrackLoudness(-15.7f, -2.1f))
            writer.flushIfDirty()

            val reader = LoudnessCatalog(dir)
            reader.loadFromDisk()
            assertEquals(2, reader.size())
            assertEquals(-8.3f, reader.get("1001")!!.integratedLufs, 0.01f)
            assertEquals(-2.1f, reader.get("1002")!!.truePeakDb, 0.01f)
            assertNull(reader.get("9999"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun eqBandsEncodingFormattingAndCoverLimitHintsWorkProperly() {
        val encoded = encodeEqBands(listOf(5.5f, -2.0f, 0f, 12.0f, -15.0f))
        val decoded = decodeEqBands(encoded)
        assertEquals(listOf(5.5f, -2.0f, 0f, 10.0f, -10.0f), decoded)
        assertEquals(EqPreset.FLAT.bandsDb, decodeEqBands("corrupted"))

        assertEquals("0 дБ", formatDb(0f))
        assertEquals("+3 дБ", formatDb(3.0f))
        assertTrue(formatDb(-2.5f).startsWith("-2"))
        assertEquals("1×", formatSpeed(1.0f))
        assertEquals("1.25×", formatSpeed(1.25f))

        assertTrue(coverCacheLimitHint(30).contains("1 000"))
        assertTrue(coverCacheLimitHint(60).contains("2 000"))
        assertTrue(coverCacheLimitHint(100).contains("3 300"))
    }
}
