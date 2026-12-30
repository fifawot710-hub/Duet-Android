package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.fullSource
import app.duet.mobile.queue.previewId
import app.duet.mobile.queue.previewSource
import app.duet.mobile.sources.yandex.YandexOAuth
import app.duet.mobile.sources.yandex.challenge
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.*
import org.junit.Test

class YandexOAuthTest : app.duet.mobile.LocalizedTest() {
    private fun params(form: String) = form.split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='),"UTF-8")
    }

    @Test fun loginUsesOnlyMusicAndBindsCodeToBrowserRequest() {
        val flow = YandexOAuth()
        val uri = URI(flow.url)
        assertEquals("https://oauth.yandex.ru/authorize",flow.url.substringBefore('?'))
        val start = params(uri.rawQuery)
        assertEquals("music:api-public",start["scope"])
        assertEquals("code",start["response_type"])
        assertEquals("https://oauth.yandex.ru/verification_code",start["redirect_uri"])
        assertEquals("S256",start["code_challenge_method"])
        assertFalse(start.containsKey("code_verifier"))
        assertFalse(start.containsKey("client_secret"))
        val exchange = params(flow.requestBody("0012345"))
        assertEquals("0012345",exchange["code"])
        assertEquals(start["client_id"],exchange["client_id"])
        assertFalse(exchange.containsKey("client_secret"))
        assertEquals(start["code_challenge"],challenge(exchange.getValue("code_verifier")))
        assertNotEquals(flow.url,YandexOAuth().url)
    }

    @Test fun onlyExplicitExperimentRequestsBothPublicPermissions() {
        val test = YandexOAuth(withMajor = true)
        val request = params(URI(test.url).rawQuery)
        assertEquals("music:api-public music:major-public-api",request["scope"])
        assertEquals(params(URI(YandexOAuth().url).rawQuery)["client_id"],request["client_id"])
        assertFalse(test.requestBody("0012345").contains("scope"))
        assertEquals("music:api-public",params(URI(YandexOAuth().url).rawQuery)["scope"])
    }

    @Test fun differentiateRequestedRightsFromReducedResponse() {
        val test = YandexOAuth(withMajor = true)
        assertEquals("Запрос: Музыка + Major",test.scopeResult(null))
        assertEquals("Права: Музыка + Major",test.scopeResult("music:major-public-api  music:api-public"))
        assertTrue(test.scopeResult("music:api-public").contains("Major не выдан"))
        assertTrue(test.scopeResult("music:major-public-api").contains("нет базового права"))
        assertEquals("Запрос: Музыка",YandexOAuth().scopeResult(null))
    }

    @Test fun rejectInvalidCodes() {
        listOf("","123","some url","1234&x=y","1234\n","1".repeat(129)).forEach {
            assertThrows(IllegalArgumentException::class.java) { YandexOAuth().requestBody(it) }
        }
    }

    @Test fun fullPlaybackHasASeparateTrackKey() {
        val t = Track(Source.YANDEX,"75049876","Капли","Дора",198680,"13158280")
        val full = t.fullSource()
        assertEquals("duet://yandex/75049876",full.address)
        assertEquals(t.id,fullId(full.key))
        assertEquals(t.artist,full.artist)
        assertNull(previewId(full.key))
        assertNull(fullId(t.previewSource().key))
        assertNull(fullId("vk/1"))
        assertNull(fullId("yandex/2?x=3"))
        assertThrows(IllegalArgumentException::class.java) { Track(Source.VK,"4_1","a","b",1234).fullSource() }
    }
}
