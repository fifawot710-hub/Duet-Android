package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.core.matching
import app.duet.mobile.core.networkIssue
import app.duet.mobile.core.siteGroup
import app.duet.mobile.core.weave
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val a = Track(Source.YANDEX,"3","Всё", "Свет", 3000)
    private val b = Track(Source.VK,"-5_3","Всё", "Свет", 3010)
    private val c = Track(Source.VK,"7_2","Лето", "Море", 1000)
    private val tracks = weave(listOf(a), listOf(b,c))
    @Test fun yandexSearchUsesArtistAndTitleAndPreservesExactLink() {
        val song = Track(Source.YANDEX,"75049876"," Капли ","  Дора ",198680,"13158280")
        assertEquals("Дора Капли",song.yandexQuery)
        assertEquals("https://music.yandex.ru/album/13158280/track/75049876",song.playerLink)
        assertEquals("Свет Всё",a.yandexQuery)
        assertEquals("Капли",song.copy(artist="").yandexQuery)
        assertNull(song.copy(title="  ").yandexQuery)
        assertNull(b.yandexQuery)
        assertEquals(b.link,b.playerLink)
    }
    @Test fun order() {
        assertEquals(listOf(a,b,c), tracks)
        assertEquals(listOf(a), weave(listOf(a), emptyList()))
        assertEquals(listOf(b,c), weave(emptyList(), listOf(b,c)))
        assertEquals(0, weave(emptyList<Int>(), emptyList()).size)
    }
    @Test fun filterKeepsBothCopies() {
        assertEquals(listOf(a,b), tracks.matching(null, "   все СВЕТ "))
        assertEquals(listOf(b), tracks.matching(Source.VK,"всё"))
        assertTrue(tracks.matching(Source.YANDEX,"море").isEmpty())
        assertEquals(tracks, tracks.matching(null,""))
        assertNotEquals(a.key,b.key)
    }
    @Test fun origins() {
        Source.ONLINE_SERVICES.forEach { assertTrue(it.permits(it.home)); assertTrue(it.permits(it.login)) }
        assertFalse(Source.LOCAL.permits("https://vk.com/"))
        assertTrue(Source.YANDEX.permits(a.link))
        assertTrue(Source.VK.permits(b.link))
        assertTrue(Source.VK.permits("https://id.vk.ru/"))
        listOf("https://notvk.com/", "https://vk.com.bad.org", "https://evil@vk.com", "http://vk.com",
            "https://vk.com:444", "file:///data", "javascript:void(0)",a.link)
            .forEach { assertFalse(it, Source.VK.permits(it)) }
        assertThrows(IllegalArgumentException::class.java) { Source.VK.trackLink("2_2?other") }
    }
    @Test fun duration() {
        assertEquals("3:05",clock(185234))
        assertEquals("0:00",clock(-1))
    }
    @Test fun accountChecksAreIndependentOfMusic() {
        assertEquals("https://music.yandex.ru/collection", Source.YANDEX.home)
        assertEquals("https://id.yandex.ru/", Source.YANDEX.profile)
        assertEquals("https://vk.ru/audio",Source.VK.home)
        assertEquals("https://m.vk.ru/feed", Source.VK.profile)
        Source.ONLINE_SERVICES.forEach { s ->
            assertTrue(s.permits(s.profile))
            assertFalse(s.profile == s.home)
            assertFalse(s.login.contains("music.yandex"))
            assertFalse(s.profile == s.login)
        }
    }
    @Test fun logsHaveFixedCategoriesOnly() {
        assertEquals("vk-id",siteGroup("id.vk.ru"))
        assertEquals("other",siteGroup("personal.vk.ru"))
        assertEquals("unknown",networkIssue("unrecognised private data"))
        assertEquals("cancel",networkIssue("net::ERR_ABORTED for private address"))
    }
    @Test fun routing() {
        assertEquals("re.sova.five",b.source.players.first())
        assertEquals("https://vk.com/audio-5_3",b.link)
        assertEquals("https://music.yandex.ru/track/3",a.link)
        assertEquals(listOf("ru.yandex.music"),a.source.players)
    }
    @Test fun playbackLinkPreservesExactRecordingAndWebsite() {
        val full = a.copy(albumId="217")
        assertEquals("https://music.yandex.ru/album/217/track/3", full.playerLink)
        assertEquals(a.link, full.link)
        assertEquals(a.key, full.key)
        assertEquals("https://music.yandex.ru/track/3", a.playerLink)
        assertEquals(a.playerLink, a.copy(albumId="2/track/7").playerLink)
        assertEquals(b.link, b.copy(albumId="217").playerLink)
    }
    @Test fun nonOpeningAlbumTrackDoesNotStartTrackOne() {
        val ninth = Track(Source.YANDEX, "90009", "Девятый трек", "Тест", 123000, "90000")
        assertEquals("https://music.yandex.ru/album/90000/track/90009", ninth.playerLink)
        assertEquals("https://music.yandex.ru/track/90009", ninth.copy(albumId=null).playerLink)
        assertEquals("https://vk.com/audio-5_3", b.playerLink)
    }
}
