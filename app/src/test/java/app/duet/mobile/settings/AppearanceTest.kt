package app.duet.mobile.settings

import androidx.datastore.preferences.core.*
import app.duet.mobile.ui.theme.colors
import app.duet.mobile.updates.compareVersions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppearanceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun oldDataFollowsSystemAndOverridesInheritLive() {
        val original = AppearancePrefs.read(emptyPreferences())
        assertEquals(Look.LIGHT, original.resolve(false))
        assertEquals(Look.DARK, original.resolve(true))
        val modified = original.copy(base = Look.MIDNIGHT, player = Look.CLASSIC)
        assertEquals(Look.CLASSIC, modified.resolve(false, modified.player))
        assertEquals(Look.MIDNIGHT, modified.resolve(false, modified.lyrics))
        assertEquals(Look.LIGHT, modified.resolve(false, Look.SYSTEM))
        assertEquals(Locale.ENGLISH, AppLanguage.SYSTEM.resolve(Locale.ENGLISH))
        assertEquals("ru", AppLanguage.RUSSIAN.resolve(Locale.ENGLISH).language)
        assertTrue(compareVersions("1.3-a1", "1.2") > 0)
        assertTrue(compareVersions("1.3", "1.3-a1") > 0)
    }

    @Test fun invalidSettingsAndNewerSchemaAreNotOverwritten() {
        val p = mutablePreferencesOf(
            stringPreferencesKey("appearance_base") to "UNKNOWN",
            intPreferencesKey("appearance_format") to 1,
            stringPreferencesKey("app_language") to "unknown"
        )
        assertEquals(Appearance(), AppearancePrefs.read(p))
        assertEquals(AppLanguage.SYSTEM, AppearancePrefs.language(p))
        p[intPreferencesKey("appearance_format")] = 2
        assertThrows(IllegalStateException::class.java) { AppearancePrefs.write(p, Appearance()) }
        assertEquals("UNKNOWN", p[stringPreferencesKey("appearance_base")])
    }

    @Test fun upgradePreviewFailureAndReopen() = runBlocking {
        val file = folder.root.resolve("isolated.preferences_pb")
        val tab = stringPreferencesKey("start_tab")
        val swipe = booleanPreferencesKey("swipe_cover_next")
        val chosen = Appearance(Look.DARK, Look.LIGHT, Look.MIDNIGHT)
        suspend fun open(block: suspend (androidx.datastore.core.DataStore<Preferences>) -> Unit) {
            val job = SupervisorJob()
            try {
                block(PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file })
            } finally { job.cancelAndJoin() }
        }
        // The Android DataStore backend uses File.renameTo, which cannot replace
        // existing files on a Windows JVM. Exercise a real initial commit and reopen,
        // plus the same preference transforms used on an existing Android installation.
        val legacy = mutablePreferencesOf(tab to "WAVE", swipe to true)
        AppearancePrefs.setPreview(legacy, Look.CLASSIC)
        AppearancePrefs.setLanguage(legacy, AppLanguage.ENGLISH)
        assertEquals(Appearance(), AppearancePrefs.read(legacy))
        AppearancePrefs.write(legacy, chosen)
        open { ds ->
            ds.updateData { legacy.toPreferences() }
            val failed = runCatching {
                ds.edit {
                    AppearancePrefs.write(it, Appearance())
                    throw IOException("test transaction aborted")
                }
            }
            assertTrue(failed.exceptionOrNull() is IOException)
        }
        open { ds ->
            val saved = ds.data.first()
            assertEquals(chosen, AppearancePrefs.read(saved))
            assertEquals(Look.CLASSIC, AppearancePrefs.preview(saved))
            assertEquals(AppLanguage.ENGLISH, AppearancePrefs.language(saved))
            assertEquals("WAVE", saved[tab])
            assertEquals(true, saved[swipe])
            val reset = saved.toMutablePreferences()
            AppearancePrefs.write(reset, Appearance())
            assertEquals(Appearance(), AppearancePrefs.read(reset))
        }
    }

    @Test fun contrastOfSolidRolePairs() {
        fun ratio(a: Color, b: Color): Float {
            val x = a.luminance()
            val y = b.luminance()
            return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f)
        }
        for (look in Look.entries) {
            val c = look.colors(false)
            assertTrue("$look on accent", ratio(c.accent, c.onAccent) >= 4.5f)
            for (bg in listOf(c.background, c.surface, c.raised, c.selected)) {
                for (fg in listOf(c.text, c.muted, c.link, c.error, c.yandex, c.vk, c.local)) {
                    assertTrue("$look: $fg on $bg", ratio(fg, bg) >= 4.5f)
                }
            }
        }
    }
}
