package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.sources.yandex.Offer
import app.duet.mobile.sources.yandex.YandexHttp
import app.duet.mobile.sources.yandex.YandexMusic
import app.duet.mobile.sources.yandex.refusalHint
import app.duet.mobile.ui.library.yandexPlayIntent
import java.io.IOException
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic responses only. Never opens a browser, logs in, or starts audio. */
class YandexContractTest {
    @Test fun sendOnlyOneSearchStringToYandex() {
        val track = Track(Source.YANDEX,"75049876","Капли","Дора",198680,"13158280")
        val search = requireNotNull(track.yandexPlayIntent())
        assertEquals("ru.yandex.music",search.`package`)
        assertEquals("android.media.action.MEDIA_PLAY_FROM_SEARCH",search.action)
        assertEquals(setOf("query"),search.extras?.keySet())
        assertEquals("Дора Капли",search.getStringExtra("query"))
        assertNull(search.data)
        assertNull(Track(Source.VK,"4_1","Капли","Дора",198680).yandexPlayIntent())
    }

    @Test fun safeReasonsOnly() {
        assertEquals("права приложения",refusalHint("""{"error":{"name":"forbidden","message":"insufficient scope id=private"}}"""))
        assertEquals("forbidden",refusalHint("""{"error":{"name":"forbidden","message":"private"}}"""))
        assertEquals("",refusalHint("""{"error":{"name":"private","message":"unknown private details"}}"""))
        assertEquals("",refusalHint("not-json"))
    }

    private fun sample(preview: Any, codec: String = "mp3") = JSONObject()
        .put("preview",preview).put("codec",codec).put("downloadInfoUrl","https://example.org/sample")

    @Test fun explicitFullFlagRequired() {
        assertEquals(Offer.NONE,YandexMusic.classify(JSONArray()))
        assertEquals(Offer.NONE,YandexMusic.classify(JSONArray().put(sample("false"))))
        assertEquals(Offer.PREVIEW,YandexMusic.classify(JSONArray().put(sample(true))))
        assertEquals(Offer.OTHER,YandexMusic.classify(JSONArray().put(sample(false,"aac"))))
        assertEquals(Offer.FULL,YandexMusic.classify(JSONArray().put(sample(true)).put(sample(false))))
        assertFalse(YandexMusic.connected)
        try {
            YandexMusic.url("75049876",false)
            fail("No authorized stream without login")
        } catch (_: IOException) {}
    }

    @Test fun rejectUntrustedStorageBeforeNetwork() {
        listOf("https://storage.mds.yandex.net.example.org","https://evil@storage.mds.yandex.net",
            "http://storage.mds.yandex.net","https://storage.mds.yandex.net:8080").forEach {
            try {
                YandexHttp.descriptor(URI("$it/file-download-info/test?q=1"))
                fail("Unsafe address accepted")
            } catch (_: IllegalArgumentException) {}
        }
    }
}
