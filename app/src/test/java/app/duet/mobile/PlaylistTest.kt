package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.matching
import app.duet.mobile.playback.streamFormat
import app.duet.mobile.queue.AudioFormat
import app.duet.mobile.queue.itemService
import app.duet.mobile.queue.playlist
import app.duet.mobile.queue.previewSource
import org.junit.Assert.*
import org.junit.Test

class PlaylistTest : app.duet.mobile.LocalizedTest() {
    private val y = Track(Source.YANDEX, "12", "Тёплый дождь", "Север", 48_000)
    private val v = Track(Source.VK, "-77_1", y.title, y.artist, 36_000)
    private val c = Track(Source.YANDEX, "13", "Другое", "Исполнитель", 90_000)
    private val rows = listOf(y,v,c)
    private val both = Source.entries.toSet()

    @Test fun matchingTitlesDoNotConfuseSelection() {
        val plan = playlist(rows.matching(null, "теплый север"), v, both)!!
        assertEquals(listOf("yandex/12","vk/-77_1"),plan.items.map{ it.key })
        assertEquals(1,plan.start)
        assertEquals(AudioFormat.AUTO,plan.items[1].format)
    }

    @Test fun startIndexCountsOnlyPlayableRows() {
        val plan = playlist(rows,c,setOf(Source.YANDEX))!!
        assertEquals(listOf("yandex/12","yandex/13"),plan.items.map { it.key })
        assertEquals(1,plan.start)
        assertEquals(listOf("vk/-77_1"),playlist(rows,v,setOf(Source.VK))!!.items.map { it.key })
        assertNull(playlist(rows,v,emptySet()))
        assertNull(playlist(rows.take(2),c,both))
        assertNull(playlist(emptyList(),v,both))
    }

    @Test fun previewIsIsolated() {
        val plan = playlist(rows,c,setOf(Source.VK))!!
        assertEquals(listOf(c.previewSource()),plan.items)
        assertEquals(0,plan.start)
        assertNull(itemService(plan.items.first().key))
        assertNull(itemService("sample/apple"))
        assertEquals(Source.VK,itemService("vk/-77_1"))
        assertEquals(Source.YANDEX,itemService("yandex/12"))
    }

    @Test fun hlsDetectionUsesThePathNotQuery() {
        assertEquals(AudioFormat.HLS,streamFormat("https://example.org/a/LIST.M3U8?t=123"))
        assertEquals(AudioFormat.HLS,streamFormat("https://example.org/music/track.m3u8"))
        assertEquals(AudioFormat.MP3,streamFormat("https://example.org/a.mp3?ref=example.m3u8"))
        assertEquals(AudioFormat.MP3,streamFormat("https://example.org/no-extension"))
    }
}
