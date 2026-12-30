package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.playback.NetworkDemo
import app.duet.mobile.playback.StreamCatalog
import app.duet.mobile.queue.AudioFormat
import app.duet.mobile.queue.QueueSource
import app.duet.mobile.queue.previewId
import app.duet.mobile.queue.previewSource
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class StreamCatalogTest : app.duet.mobile.LocalizedTest() {
    @Test fun previewUsesTrackNotAlbumAndNeverReplacesFullPlayback() {
        val track = Track(Source.YANDEX,"75049876","Капли","Дора",198680,"13158280")
        val item = track.previewSource()
        assertEquals("duet://preview/75049876", item.address)
        assertEquals("75049876", previewId(item.key))
        assertEquals(track.title, item.title)
        assertTrue(item.artist.contains("фрагмент"))
        listOf("yandex/42","vk/42","preview/","preview/42?token","preview/-1","preview/1/2","xpreview/42")
            .forEach { assertNull(previewId(it)) }
        assertThrows(IllegalArgumentException::class.java) {
            Track(Source.VK,"123_456","Капли","Дора",198680).previewSource()
        }
    }
    @Test fun resolvesOnOpenInsteadOfFreezingFirstUrl() {
        var opens = 0
        val resolver = StreamCatalog { "https://example.org/song?version=${++opens}" }
        val song = QueueSource("test/123","Song","Artist", AudioFormat.MP3)
        assertEquals(0,opens)
        assertEquals("https://example.org/song?version=1",resolver.onOpen(song.address))
        assertEquals("https://example.org/song?version=2",resolver.onOpen(song.address))
        assertEquals("duet://test/123",song.address)
    }
    @Test fun localFilesAndChunksPassUnchanged() {
        val resolver = StreamCatalog { error("No lookup expected") }
        listOf("file:///data/music.wav","content://files/1","https://example.org/2.aac?x=3").forEach {
            assertEquals(it,resolver.onOpen(it))
        }
    }
    @Test fun noSilentReplacementOrUnsafeTarget() {
        val demo = StreamCatalog(NetworkDemo::url)
        listOf("duet://yandex/42","duet://vk/42","duet://sample/google?x=1","duet://sample/../apple").forEach {
            assertThrows(IOException::class.java) { demo.onOpen(it) }
        }
        listOf("http://insecure.example","file:///data/a","https://a:b@example.org/t","x","duet://sample/apple").forEach { url ->
            assertThrows(IOException::class.java) { StreamCatalog { url }.onOpen("duet://test/1") }
        }
    }
    @Test fun mixedQueueHasDistinctFormats() {
        val resolver=StreamCatalog(NetworkDemo::url)
        assertEquals(listOf(AudioFormat.MP3,AudioFormat.HLS),NetworkDemo.items.map { it.format })
        assertEquals(listOf("mp3","m3u8"),NetworkDemo.items.map { resolver.onOpen(it.address).substringAfterLast('.') })
    }
}
