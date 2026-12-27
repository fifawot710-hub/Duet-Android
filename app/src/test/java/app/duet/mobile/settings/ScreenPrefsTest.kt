package app.duet.mobile.settings

import androidx.datastore.preferences.core.mutablePreferencesOf
import app.duet.mobile.ui.settings.settingsMatch
import org.junit.Assert.*
import org.junit.Test

class ScreenPrefsTest {
    @Test fun tabsPreserveMeaningAndAlwaysOfferSettings() {
        val prefs = mutablePreferencesOf()
        for (i in 0..3) assertEquals(i, ScreenPrefs.read(prefs).start(i))
        prefs[ControlSet.TABS.key] = "5,2,4,0,3,6,1:5,2"
        val s = ScreenPrefs.read(prefs)
        assertEquals(listOf(5,2,3), s[ControlSet.TABS].active)
        assertEquals(5,s.start(1))
        assertEquals(2,s.start(2))
        for (raw in listOf("", "oops", "0,0,1:9", "0,1,2,3,4,5,6:", "6,5,4,3,2,1,0:99")) {
            assertTrue(3 in ControlSet.TABS.read(raw).active)
        }
        assertEquals(listOf(1),ControlSet.MINI.read("1,2,0:").active)
    }
    @Test fun themeDoesNotResetActionsOrLayout() {
        val p = mutablePreferencesOf()
        p[ControlSet.TOOLS.key] = "5,4,3,2,1,0:1,2"
        p[ScreenPrefs.key(ScreenOpt.LAYOUT)] = 3
        p[ScreenPrefs.key(ScreenOpt.THICK)] = -1
        p[ScreenPrefs.freeze] = 0xffaa44
        val before = ScreenPrefs.read(p)
        assertEquals(listOf(2,1),before[ControlSet.TOOLS].active)
        assertEquals(3,before[ScreenOpt.LAYOUT])
        assertEquals(5,before[ScreenOpt.THICK])
        ThemeHistory.commit(p, ThemeHistory.read(p), ThemeDraft(Look.MIDNIGHT))
        assertEquals(before, ScreenPrefs.read(p))
    }
    @Test fun numericStartAndResetAreIndependentOfDisplayOrder() {
        for (tab in StartTab.entries) {
            assertEquals(tab, StartTab.fromName(tab.index.toString()))
            assertEquals(tab, StartTab.fromName(tab.name))
        }
        assertEquals(StartTab.FAVORITES, StartTab.fromName("42"))
        for (set in ControlSet.entries) {
            val read = set.read(null)
            assertEquals(read, set.read(read.encode()))
            assertEquals(set.ids, read.order.sorted())
        }
        val original = ControlSet.TOOLS.read("5,4,3,2,1,0:4,1")
        assertEquals(listOf(4,1),original.active)
        assertEquals(ControlSet.TOOLS.ids, original.order.sorted())
    }

    @Test fun invalidSettingsCannotCreateOutOfBoundsIndexes() {
        val prefs = mutablePreferencesOf()
        for (option in ScreenOpt.entries) {
            assertTrue(option.default in option.min..option.max)
            prefs[ScreenPrefs.key(option)] = option.max + 1
        }
        val restored = ScreenPrefs.read(prefs)
        for (option in ScreenOpt.entries) assertEquals(option.default,restored[option])
    }

    @Test fun settingsSearch() {
        assertTrue(settingsMatch("ТЕМная тема","Тема плеера","Тёмная"))
        assertTrue(settingsMatch("PLAY lay","Player layout"))
        assertFalse(settingsMatch("other","Player layout"))
    }
}
