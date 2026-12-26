package app.duet.mobile.settings

import androidx.datastore.preferences.core.*
import app.duet.mobile.settings.Param.*
import app.duet.mobile.ui.theme.palette
import app.duet.mobile.ui.settings.swatches
import org.junit.Assert.*
import org.junit.Test

class DesignEditorTest {
    @Test fun defaultsAndOvernightBoundaries() {
        val theme = ThemeDraft().edit(SCHEDULE, 1)
        assertFalse(theme.night(true, 1199))
        assertTrue(theme.night(false, 1200))
        assertTrue(theme.night(false, 0))
        assertTrue(theme.night(false, 479))
        assertFalse(theme.night(true, 480))
        assertFalse(theme.edit(NIGHT, 180).night(true, 150))
        assertTrue(theme.edit(NIGHT, 180).night(false, 479))
    }

    @Test fun resetRestoresInheritanceAndRoundTripKeepsOverrides() {
        val original = ThemeDraft(Look.CLASSIC)
        val changed = original.edit(RADIUS, 38).edit(CARD, 4).edit(ARTISTFONT, 4)
            .paint(true, PaintRole.BG, 0).paint(false, PaintRole.YA, 0x740000)
        assertEquals(changed, ThemeDraft.decode(changed.encode()))
        assertEquals(38, changed.edit(CARD, null).radius(CARD))
        assertEquals(4, changed.radius(CARD))
        assertEquals(original, changed.reset(1).reset(3).reset(0))
        assertNull(ThemeDraft.decode("1:SYSTEM;vMODE:4"))
        assertNull(ThemeDraft.decode("2:SYSTEM"))
        assertNull(ThemeDraft.decode("1:SYSTEM;dTEXT:-1"))
    }

    @Test fun readableGeneratedColorsAndManualConflict() {
        assertTrue(swatches.distinct().size >= 24)
        for (color in swatches + listOf(0,0xffffff)) for (look in Look.entries) {
            for (night in listOf(true,false)) {
                val theme = ThemeDraft(look).edit(SEED,color)
                val errors = theme.palette(night).conflicts
                assertTrue("$look $color $night $errors", errors.isEmpty())
            }
        }
        val invalid = ThemeDraft().paint(true,PaintRole.TEXT,0)
        assertTrue(PaintRole.TEXT in invalid.palette(true).conflicts)
        assertTrue(invalid.palette(false).conflicts.isEmpty())
    }

    @Test fun oldPreviewAndPreviousAppliedAreIndependentOfLanguage() {
        val p = mutablePreferencesOf()
        AppearancePrefs.setPreview(p, Look.MIDNIGHT)
        AppearancePrefs.setLanguage(p, AppLanguage.ENGLISH)
        val a = ThemeHistory.read(p)
        assertEquals(Look.MIDNIGHT, a.preset)
        val b = ThemeDraft().edit(FONT, 3)
        ThemeHistory.commit(p,a,b)
        assertEquals(a, ThemeHistory.previous(p))
        assertThrows(IllegalStateException::class.java) { ThemeHistory.commit(p,a,a) }
        assertEquals(b, ThemeHistory.read(p))
        ThemeHistory.commit(p,b,a)
        assertEquals(b, ThemeHistory.previous(p))
        assertEquals(a, ThemeHistory.read(p))
        assertEquals(AppLanguage.ENGLISH, AppearancePrefs.language(p))
        val unchanged = p.toPreferences()
        assertThrows(IllegalArgumentException::class.java) {
            ThemeHistory.commit(p,a,a.copy(values = mapOf(SIZE to -1)))
        }
        assertEquals(unchanged, p.toPreferences())
    }
}
