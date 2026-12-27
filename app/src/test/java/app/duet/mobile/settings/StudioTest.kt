package app.duet.mobile.settings

import androidx.datastore.preferences.core.mutablePreferencesOf
import app.duet.mobile.ui.theme.MusicSymbol
import app.duet.mobile.ui.theme.customized
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class StudioTest {
    @Test fun upgradeDoesNotOverrideOldRowsOrOtherSettings() {
        val old = mutablePreferencesOf(
            ControlSet.TRANSPORT.key to "3,2,1,0,4:3,2,1",
            ControlSet.TOOLS.key to "5,4,3,2,1,0:4,1",
            ScreenPrefs.key(ScreenOpt.WAVE) to 8
        )
        val p = ScreenPrefs.read(old)
        val start = StudioDraft.from(p)
        assertFalse(start.layout.free)
        assertEquals(listOf(3,2,1),start.transport.active)
        assertEquals(listOf(4,1),start.tools.active)
        val changed = start.copy(layout = start.layout.copy(
            free = true, blocks = Block.entries.reversed(), variants = mapOf(Part.LIKE to 1)))
        assertEquals(changed,StudioDraft.read(changed.encode()))
        old[Studio.key] = changed.layout.encode()
        assertEquals(changed,StudioDraft.from(ScreenPrefs.read(old)))
        assertEquals(8,ScreenPrefs.read(old).waveHeight)
        assertEquals(MusicSymbol.STAR,MusicSymbol.LIKE.customized(changed.layout.variants))
        assertEquals(MusicSymbol.CIRCLE_PAUSE,MusicSymbol.PAUSE.customized(mapOf(Part.PLAY to 1)))
    }

    @Test fun moveSwapResizeAndRejectOverlap() {
        val d = Studio()
        assertTrue(d.valid())
        val like = d.slots.getValue(Part.LIKE)
        val corner = d.place(Part.LIKE,like.copy(x=0,y=0))!!
        assertEquals(0,corner.slots.getValue(Part.LIKE).x)
        val swapped = d.place(Part.LIKE,d.slots.getValue(Part.DISLIKE))!!
        assertEquals(like,swapped.slots[Part.DISLIKE])
        assertNull(d.place(Part.LIKE,like.copy(x=110,y=100)))
        assertNull(d.place(Part.LIKE,like.copy(x=276)))
        assertNull(d.place(Part.LIKE,like.copy(width=40,height=40)))
        val smaller = d.place(Part.ART,Part.ART.slot(60,12,160))!!
        assertEquals(160,smaller.slots[Part.ART]!!.height)
        val moved = d.place(Part.SEEK,d.slots.getValue(Part.SEEK).copy(y=0))!!
        assertEquals(0,moved.slots[Part.SEEK]!!.y)
        assertEquals(88,moved.slots[Part.ART]!!.y)
        assertEquals(d.slots[Part.PLAY],moved.slots[Part.PLAY])
        assertTrue(moved.valid())
    }

    @Test fun requiredControlsAndCorruptLayout() {
        val d = Studio()
        assertNull(d.toggle(Part.PLAY))
        assertNull(d.toggle(Part.MORE))
        assertNull(d.toggle(Part.TITLE))
        assertNull(d.toggle(Part.SEEK))
        assertEquals(d,d.toggle(Part.ART)!!.toggle(Part.ART))
        for (invalid in listOf("2|bad",d.encode().replace("ART,52","ART,-1"),
            d.encode().replace("PLAY,126","PLAY,0"),d.encode().replace("ART,TITLE","ART,ART"))) {
            assertNull(Studio.decode(invalid))
            assertEquals(d,Studio.read(invalid))
        }
    }

    @Test fun dragGridAndRepeatedChangesStayValid() {
        val rng = Random(501)
        var d = Studio(free=true)
        val part = d.slots.getValue(Part.LIKE)
        assertEquals(160,part.move(82,0,true).x+24)
        assertEquals(161,part.move(82,0,false).x+24)
        for (i in 0..300) {
            val id = Part.entries.random(rng)
            val s = d.slots[id]
            val next = if (s == null || i%6 == 0) d.toggle(id)
                else d.place(id,s.move(rng.nextInt(-350,350),rng.nextInt(-600,600),i%2 == 0))
            if (next != null) d = next
            assertTrue(d.valid())
            assertEquals(d,Studio.decode(d.encode()))
        }
    }
}
