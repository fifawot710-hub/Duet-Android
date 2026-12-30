package app.duet.mobile.settings

import app.duet.mobile.sources.yandex.UncensorCatalog
import app.duet.mobile.sources.yandex.UncensorFetchOutcome
import kotlin.io.path.createTempDirectory
import org.junit.Assert.*
import org.junit.Test
import androidx.datastore.preferences.core.*

class AppSettingsTest : app.duet.mobile.LocalizedTest() {
    @Test fun resetApplicationKeepsPersonalDataAndPrivacy() {
        val retained = mutablePreferencesOf(
            stringPreferencesKey("recent_searches") to "example",
            booleanPreferencesKey("history_enabled") to false,
            booleanPreferencesKey("auto_check_updates") to false,
            stringPreferencesKey("dismissed_update_tag") to "sample",
            booleanPreferencesKey("offline_mode") to true,
            stringPreferencesKey("audio_quality") to "test"
        )
        val preferences = retained.toMutablePreferences()
        preferences[stringPreferencesKey("start_tab")] = "test"
        AppSettingsStore.resetAppPreferences(preferences)
        assertEquals(retained.asMap(), preferences.asMap())
    }

    @Test fun validateHttpsJsonUrlAcceptsStrictHttpsAndRejectsUnsafeInputs() {
        val valid = "https://raw.githubusercontent.com/fcensor-data/FkCensorData/main/list_v2.json"
        assertEquals(valid, validateHttpsJsonUrl("  $valid  "))
        assertNull(validateHttpsJsonUrl(""))
        assertNull(validateHttpsJsonUrl("http://example.invalid/list_v2.json"))
        assertNull(validateHttpsJsonUrl("https://user:pass@example.invalid/list_v2.json"))
        assertNull(validateHttpsJsonUrl("https://example.invalid:8443/list_v2.json"))
        assertNull(validateHttpsJsonUrl("https://example.invalid/has space.json"))
    }

    @Test fun formatBytesFormatsRussianUnitsCleanly() {
        assertEquals("0 Б", formatBytes(0L))
        assertEquals("512 Б", formatBytes(512L))
        assertEquals("10 КБ", formatBytes(10L * 1024L))
        assertTrue(formatBytes((8.4 * 1024 * 1024).toLong()).contains("МБ"))
        assertTrue(formatBytes((1.25 * 1024 * 1024 * 1024).toLong()).contains("ГБ"))
    }

    @Test fun recentSearchesEncodeAndDecodeDeduplicateAndCapAtEight() {
        val raw = listOf("  Летов ", "Кино", "летов", "Гражданская\nОборона", "", "А", "Б", "В", "Г", "Д", "Е", "Ж")
        val encoded = encodeRecentSearches(raw)
        val decoded = decodeRecentSearches(encoded)
        assertEquals(8, decoded.size)
        assertEquals("Летов", decoded[0])
        assertEquals("Кино", decoded[1])
        assertEquals("Гражданская Оборона", decoded[2])
        assertEquals(emptyList<String>(), decodeRecentSearches(null))
    }

    @Test fun enumParsersFallbackSafelyOnUnknownValues() {
        assertEquals(NotificationTapAction.FULL_PLAYER, NotificationTapAction.fromName("UNKNOWN"))
        assertEquals(NotificationTapAction.OPEN_APP, NotificationTapAction.fromName("OPEN_APP"))
        assertEquals(StartTab.FAVORITES, StartTab.fromName(null))
        assertEquals(StartTab.WAVE, StartTab.fromName("WAVE"))
        assertEquals(AutoSyncPolicy.EVERY_15_MIN, AutoSyncPolicy.fromName("BROKEN"))
        assertNull(AutoSyncPolicy.MANUAL_ONLY.intervalMs)

        assertEquals(LyricsAutoScroll.SEC_10, LyricsAutoScroll.fromName(null))
        assertEquals(LyricsAutoScroll.SEC_10, LyricsAutoScroll.fromName("INVALID"))
        assertEquals(LyricsAutoScroll.OFF, LyricsAutoScroll.fromName("OFF"))
        assertNull(LyricsAutoScroll.OFF.delayMs)
        assertEquals(5_000L, LyricsAutoScroll.SEC_5.delayMs)
        assertEquals(10_000L, LyricsAutoScroll.SEC_10.delayMs)
        assertEquals(30_000L, LyricsAutoScroll.SEC_30.delayMs)
        val defaults = AppSettings()
        assertEquals(LyricsAutoScroll.SEC_10, defaults.lyricsAutoScroll)
        assertTrue(defaults.lyricsKeepScreenOn)
    }

    @Test fun uncensorCatalogRespectsEnabledToggleAndSourceUrlSwitch() {
        val dir = createTempDirectory("uncensor-settings-test").toFile()
        try {
            var fetchedUrl: String? = null
            val catalog = UncensorCatalog(
                cacheDirectory = dir,
                parse = { body ->
                    body.lineSequence().mapNotNull { line ->
                        val parts = line.split('=', limit = 2)
                        if (parts.size == 2) parts[0] to parts[1] else null
                    }.toMap()
                },
                fetchRemote = { url, _ ->
                    fetchedUrl = url
                    UncensorFetchOutcome.Updated("12345=https://cdn.example.invalid/12345.mp3", "\"e1\"")
                }
            )
            catalog.loadAndRefreshIfStale(force = true)
            assertTrue(catalog.has("12345"))
            assertEquals("https://cdn.example.invalid/12345.mp3", catalog.urlFor("12345"))

            // Turning off uncensoring bypasses cached overrides without wiping them.
            catalog.enabled = false
            assertFalse(catalog.has("12345"))
            assertNull(catalog.urlFor("12345"))

            catalog.enabled = true
            assertTrue(catalog.has("12345"))

            // Rejects HTTP URL, accepts HTTPS URL switch.
            assertFalse(catalog.setSourceUrl("http://bad.example.invalid/list.json"))
            val customUrl = "https://mirror.example.invalid/list_v2.json"
            assertTrue(catalog.setSourceUrl(customUrl))
            assertFalse(catalog.setSourceUrl(customUrl))
            catalog.loadAndRefreshIfStale(force = true)
            assertEquals(customUrl, fetchedUrl)
        } finally {
            dir.deleteRecursively()
        }
    }
}
