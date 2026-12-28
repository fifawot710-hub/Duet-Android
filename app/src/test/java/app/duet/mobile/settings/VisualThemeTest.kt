package app.duet.mobile.settings

import androidx.datastore.preferences.core.*
import app.duet.mobile.ui.theme.*
import org.junit.Assert.*
import org.junit.Test

class VisualThemeTest {
    @Test fun allPresetsRoundTripAndMeetContrast() {
        assertEquals(10, gallery.size)
        gallery.forEach { (name, theme) ->
            assertEquals(theme, VisualTheme.parse(theme.encode()))
            for (dark in listOf(false,true)) {
                val palette = theme.draft.palette(dark)
                assertTrue("$name $dark: " + palette.conflicts, palette.conflicts.isEmpty())
                val c = palette.colors
                assertTrue(contrastOf(c.text,c.background) >= 4.5f)
                assertTrue(contrastOf(c.onAccent,c.accent) >= 4.5f)
            }
        }
    }

    @Test fun exportOnlyVisualAllowlistRetainsControlsAndDeviceOptions() {
        val excluded = Param.entries.filterNot { it in visualKeys }.associateWith { it.max }
        val original = ThemeDraft(values = excluded + (Param.RADIUS to 7))
        val data = VisualTheme.from(original,ScreenPrefs(frozen=1234))
        assertEquals("DUET/1|0|-|1:SYSTEM;vRADIUS:7",data.encode())
        val p = mutablePreferencesOf(ThemeShelf.font to "PRIVATE",ThemeShelf.actions to 2,
            ScreenPrefs.key(ScreenOpt.LINE) to 1,ScreenPrefs.freeze to 1234)
        ThemeHistory.commit(p,ThemeDraft(),original)
        val before = ScreenPrefs.read(p)
        ThemeShelf.apply(p,data,gallery.getValue("Pastel"))
        assertEquals(before,ScreenPrefs.read(p))
        assertEquals("PRIVATE",p[ThemeShelf.font])
        assertEquals(2,p[ThemeShelf.actions])
        excluded.forEach { (key,n) -> assertEquals(n,ThemeHistory.read(p)[key]) }
        assertEquals(original,ThemeHistory.previous(p))
        assertThrows(IllegalStateException::class.java) { ThemeShelf.apply(p,data,VisualTheme(ThemeDraft())) }
    }

    @Test fun changingAccentRespectsBackgroundAndResetsConflictingButtonOverrides() {
        val edited = ThemeDraft(Look.MIDNIGHT).edit(Param.WALL,1)
            .paint(true, PaintRole.BUTTON,0x151515).paint(false,PaintRole.BG,0xfefefe)
        val next = edited.accent(0xde283a)
        assertEquals(0xfefefe,next.light[PaintRole.BG])
        assertEquals(0,next[Param.WALL])
        assertEquals(0xde283a,next[Param.SEED])
        assertEquals(androidx.compose.ui.graphics.Color.Black,next.palette(true).colors.background)
        assertTrue(next.palette(true).conflicts.isEmpty())
    }

    @Test fun frozenColorAndUndoEvenWithIdenticalDraft() {
        val p = mutablePreferencesOf(ScreenPrefs.key(ScreenOpt.DYNAMIC) to 2,ScreenPrefs.freeze to 0xabcdef)
        val from = VisualTheme.from(ThemeHistory.read(p),ScreenPrefs.read(p))
        val next = VisualTheme(ThemeDraft())
        ThemeShelf.apply(p,from,next)
        assertNull(p[ScreenPrefs.freeze])
        val prev = VisualTheme.parse(p[ThemeShelf.previousColors]!!)
        assertEquals(from,prev)
        ThemeShelf.apply(p,next,prev)
        assertEquals(0xabcdef,p[ScreenPrefs.freeze])
    }

    @Test fun rejectUnexpectedVersionsControlsCorruptionAndOversize() {
        val h = "DUET/1|0|-|1:SYSTEM"
        for (bad in listOf("", "DUET/9|0|-|1:SYSTEM", h+";vSEEK:1", h+";vHAPTIC:1",
            h+";vRADIUS:1;vRADIUS:2", h+";vFONT:5", h+";dBG:-1", h+";vSIZE:900",
            h+";uri:file",h+";vSCHEDULE:1","X".repeat(5121),"DUET/1|3|-|1:SYSTEM"))
            assertTrue(runCatching { VisualTheme.parse(bad) }.isFailure)
    }

    @Test fun libraryEditsNeverOverwriteOrRemoveCurrentAppearance() {
        val p = mutablePreferencesOf()
        val active = gallery.getValue("Expressive")
        ThemeShelf.apply(p,gallery.getValue("Duet"),active)
        ThemeShelf.change(p,emptyMap(),null,"Проба",active)
        val one = ThemeShelf.read(p)
        for (bad in listOf("ПРОБА","Classic","a|b","")) {
            assertTrue(runCatching { ThemeShelf.change(p,one,null,bad,active) }.isFailure)
            assertEquals(one, ThemeShelf.read(p))
        }
        ThemeShelf.change(p,one,"Проба","Новая",active)
        ThemeShelf.change(p,ThemeShelf.read(p),null,"Копия",active)
        ThemeShelf.change(p,ThemeShelf.read(p),"Новая",null,null)
        assertEquals(mapOf("Копия" to active),ThemeShelf.read(p))
        assertEquals(active.draft,ThemeHistory.read(p))
    }
}
