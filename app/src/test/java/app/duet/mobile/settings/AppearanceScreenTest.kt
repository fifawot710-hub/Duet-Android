package app.duet.mobile.settings

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.mutablePreferencesOf
import app.duet.mobile.ui.settings.*
import app.duet.mobile.ui.theme.*
import org.junit.Assert.*
import org.junit.Test

class AppearanceScreenTest {
    @Test fun oldWavesAndStraightLinesSurviveUpgradeAndToggling() {
        val p = mutablePreferencesOf()
        val wave = ScreenPrefs.key(ScreenOpt.WAVE)
        val line = ScreenPrefs.key(ScreenOpt.LINE)
        assertEquals(0, ScreenPrefs.read(p).waveHeight)
        for (amplitude in 0..10) {
            p[wave] = amplitude
            assertEquals(amplitude, ScreenPrefs.read(p).waveHeight)
        }
        p[line] = 0
        assertEquals(0, ScreenPrefs.read(p).waveHeight)
        p[line] = 1
        assertEquals(10, ScreenPrefs.read(p).waveHeight)
        p[wave] = 0
        assertEquals(4, ScreenPrefs.read(p).waveHeight)
    }

    @Test fun quickSelectionKeepsHandEditsAndDoesNotOverwriteUndoOnRetap() {
        val p = mutablePreferencesOf()
        val custom = ThemeDraft().edit(Param.MODE,2).edit(Param.FONT,4)
            .edit(Param.GAP,13).edit(Param.SEED,0x114488).paint(true, PaintRole.BG,0x030508)
        ThemeHistory.commit(p,ThemeDraft(),custom)
        assertEquals(Look.DARK,custom.selectedBase)
        ThemeHistory.commit(p,custom,custom.quickBase(Look.DARK))
        assertEquals(ThemeDraft(),ThemeHistory.previous(p))
        val light = custom.quickBase(Look.LIGHT)
        ThemeHistory.commit(p,custom,light)
        assertEquals(custom,ThemeHistory.previous(p))
        val back = ThemeHistory.read(p).quickBase(Look.DARK)
        assertEquals(custom.dark,back.dark)
        for (key in listOf(Param.FONT,Param.GAP,Param.SEED)) assertEquals(custom[key],back[key])
        assertNull(custom.edit(Param.SCHEDULE,1).selectedBase)
    }

    @Test fun nestedPlayerAndLyricsColorsKeepUserMotionAndFonts() {
        val global = ThemeDraft().edit(Param.ECONOMY,1).edit(Param.ANIMATION,0)
            .edit(Param.RADIUS,32).edit(Param.SEED,1234)
        val player = global.screenColors(Look.CLASSIC)
        val lyrics = player.screenColors(Look.MIDNIGHT)
        for (d in listOf(player,lyrics)) {
            for (p in Param.entries.filter { it.group != 0 }) assertEquals(global[p],d[p])
            assertFalse(Param.SEED in d.values)
            assertEquals(0,d.duration(Param.ART))
            assertEquals(0,d.duration(Param.HEART))
        }
    }

    @Test fun dependenciesExplainHiddenValuesWithoutChangingStoredChoices() {
        val d = ThemeDraft()
        val options = ScreenPrefs(mapOf(ScreenOpt.RATE to 8, ScreenOpt.MINI to 2))
        assertNotNull(options.blocked(ScreenOpt.SUBTITLE,d))
        assertNotNull(options.blocked(ScreenOpt.RATE,d))
        val wave = options.copy(values = options.values + (ScreenOpt.LINE to 1))
        assertNotNull(wave.blocked(ScreenOpt.RATE,d.edit(Param.ANIMATION,0)))
        assertNull(wave.blocked(ScreenOpt.RATE,d))
        assertEquals(8,wave[ScreenOpt.RATE])
        assertNotNull(d.blocked(Param.VELOCITY,31))
        assertNull(d.edit(Param.SCROLL,1).blocked(Param.VELOCITY,31))
        for (q in listOf("шкала времени","ползунок песни","перемотка","полоса прогресса","seek bar"))
            assertTrue(settingsMatch(q,progressAliases))
    }

    @Test fun recommendedColorsMeetContrastOnEveryBackground() {
        for (night in listOf(false,true)) {
            val backgrounds = backgroundChoices(night)
            assertEquals(5,backgrounds.distinct().size)
            val accents = accentChoices(night)
            assertEquals(10,accents.distinct().size)
            for (bg in backgrounds + 0) for (seed in accents) {
                if (!night && bg == 0) continue
                val look = if (bg == 0) Look.MIDNIGHT else if (night) Look.DARK else Look.LIGHT
                val p = ThemeDraft(look).paint(night,PaintRole.BG,bg).edit(Param.SEED,seed).palette(night)
                assertTrue(p.conflicts.toString(),p.conflicts.isEmpty())
                assertEquals(Color(bg or -0x1000000),p.colors.background)
                assertTrue(contrastOf(Color(seed or -0x1000000),p.colors.background) >= 4.5f)
                assertTrue(contrastOf(p.colors.link,p.colors.background) >= 4.5f)
                assertTrue(contrastOf(p.colors.accent,p.colors.background) >= 4.5f)
                assertTrue(contrastOf(p.colors.onAccent,p.colors.accent) >= 4.5f)
            }
        }
    }

    @Test fun oledNeverUsesTheDarkOverrideAndCustomInkIsChecked() {
        val dark = ThemeDraft(Look.DARK).paint(true, PaintRole.BG, 0x211a16)
        val oled = dark.edit(Param.MODE,3).edit(Param.SEED,0x331600)
        val p = oled.palette(true)
        assertEquals(Color.Black,p.colors.background)
        assertTrue(contrastOf(p.colors.link,Color.Black) >= 4.5f)
        assertTrue(PaintRole.BUTTON in oled.paint(true,PaintRole.BUTTON,0x331600).palette(true).conflicts)
        assertEquals(dark.palette(true).colors.background, oled.edit(Param.MODE,2).palette(true).colors.background)
    }

    @Test fun sampleRowsAreValidForBothSourcesAndFastScrolling() {
        val tracks = previewLibrary().tracks
        assertTrue(tracks.size >= 100)
        assertEquals(2, tracks.map { it.source }.distinct().size)
        assertEquals(tracks.size, tracks.map { it.key }.distinct().size)
        assertTrue(tracks.all { it.coverUrl == null && it.localUri == null })
    }

    @Test fun continuousSliderRoundsOnlySelection() {
        assertEquals(400,roundedSetting(443.6f,100..700,100))
        assertEquals(500,roundedSetting(454f,100..700,100))
        assertEquals(48,roundedSetting(47.1f,48..96,1))
        assertEquals(96,roundedSetting(96.8f,48..96,1))
    }

    @Test fun navigationSizeDoesNotChangeFastScrollOrTheme() {
        val prefs = mutablePreferencesOf()
        prefs[ScreenPrefs.key(ScreenOpt.BAR_HEIGHT)] = 48
        prefs[ScreenPrefs.key(ScreenOpt.FAST)] = 0
        ThemeHistory.commit(prefs,ThemeHistory.read(prefs),ThemeDraft(Look.LIGHT))
        ThemeHistory.commit(prefs,ThemeHistory.read(prefs),ThemeDraft(Look.DARK))
        assertEquals(Look.LIGHT,ThemeHistory.previous(prefs)?.preset)
        assertEquals(48,ScreenPrefs.read(prefs)[ScreenOpt.BAR_HEIGHT])
        assertEquals(0,ScreenPrefs.read(prefs)[ScreenOpt.FAST])
    }
}
